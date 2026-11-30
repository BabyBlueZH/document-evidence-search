package io.github.babybluezh.evidence;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.apache.tika.exception.TikaException;
import org.apache.tika.extractor.EmbeddedDocumentExtractor;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.microsoft.ooxml.OOXMLParser;
import org.apache.tika.parser.pdf.PDFParser;
import org.apache.tika.parser.pdf.PDFParserConfig;
import org.apache.tika.parser.txt.TXTParser;
import org.apache.tika.sax.BodyContentHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.xml.sax.ContentHandler;
import org.xml.sax.SAXException;

@Service
class DocumentLibrary {
    record ImportResult(String source, String file, String revision, int segments, boolean unchanged) {}
    record Hit(String source, String file, String revision, int segment, String excerpt, float score) {}
    private record Extracted(String name, String text) {}
    private static final int SEGMENT_LENGTH = 480;
    private final Path index;

    DocumentLibrary(@Value("${evidence.index}") Path index) throws IOException {
        this.index = Files.createDirectories(index);
    }

    public synchronized ImportResult importFile(String source, String filename, byte[] bytes) throws IOException {
        if (source == null || !source.matches("[a-zA-Z0-9_-]{1,80}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文档编号限 1 至 80 位字母、数字、短横线或下划线");
        }
        String digest = sha256(bytes);
        try (var directory = FSDirectory.open(index); var analyzer = new StandardAnalyzer()) {
            var existing = current(directory, source);
            if (existing != null && digest.equals(existing.revision())) {
                return new ImportResult(source, existing.file(), digest, existing.segments(), true);
            }
            var cleanFile = filename == null ? "" : filename.replace('\\', '/');
            cleanFile = cleanFile.substring(cleanFile.lastIndexOf('/') + 1);
            if (cleanFile.length() > 180 || bytes.length == 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件为空或文件名过长");
            }
            var extracted = extract(cleanFile, bytes);
            var chunks = segments(extracted.text());
            if (chunks.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "没有提取到可检索文本");
            }
            var documents = new ArrayList<Document>();
            for (int i = 0; i < chunks.size(); i++) {
                var doc = storedIdentity(source, extracted.name(), digest);
                doc.add(new StoredField("segment", i + 1));
                doc.add(new TextField("body", chunks.get(i), Field.Store.YES));
                documents.add(doc);
            }
            var header = storedIdentity(source, extracted.name(), digest);
            header.add(new StringField("header", source, Field.Store.NO));
            header.add(new StoredField("segments", chunks.size()));
            documents.add(header);

            // Lucene commits all segments of one revision together. Failed extraction leaves the
            // last committed revision searchable, and close without an explicit commit rolls back.
            try (var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer).setCommitOnClose(false))) {
                writer.updateDocuments(new Term("source", source), documents);
                writer.commit();
            }
            return new ImportResult(source, extracted.name(), digest, chunks.size(), false);
        }
    }

    List<Hit> search(String text) throws IOException {
        if (text == null || text.isBlank() || text.length() > 160) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 160 个字符");
        }
        try (var analyzer = new StandardAnalyzer(); var directory = FSDirectory.open(index)) {
            var terms = new LinkedHashSet<String>();
            try (var tokens = analyzer.tokenStream("body", text)) {
                var term = tokens.addAttribute(CharTermAttribute.class);
                tokens.reset();
                while (tokens.incrementToken()) terms.add(term.toString());
                tokens.end();
            }
            if (terms.isEmpty()) return List.of();
            if (terms.size() > 32) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "搜索词过多");
            var query = new BooleanQuery.Builder();
            terms.forEach(term -> query.add(new TermQuery(new Term("body", term)), BooleanClause.Occur.MUST));
            if (!DirectoryReader.indexExists(directory)) return List.of();
            try (var reader = DirectoryReader.open(directory)) {
                var searcher = new IndexSearcher(reader);
                var fields = reader.storedFields();
                var hits = new ArrayList<Hit>();
                for (var score : searcher.search(query.build(), 20).scoreDocs) {
                    var doc = fields.document(score.doc);
                    hits.add(new Hit(doc.get("source"), doc.get("file"), doc.get("revision"),
                            doc.getField("segment").numericValue().intValue(), doc.get("body"), score.score));
                }
                return hits;
            }
        }
    }

    private static ImportResult current(Directory directory, String source) throws IOException {
        if (!DirectoryReader.indexExists(directory)) return null;
        try (var reader = DirectoryReader.open(directory)) {
            var hits = new IndexSearcher(reader).search(new TermQuery(new Term("header", source)), 1).scoreDocs;
            if (hits.length == 0) return null;
            var header = reader.storedFields().document(hits[0].doc);
            return new ImportResult(source, header.get("file"), header.get("revision"),
                    header.getField("segments").numericValue().intValue(), false);
        }
    }

    private static Document storedIdentity(String source, String file, String digest) {
        var doc = new Document();
        doc.add(new StringField("source", source, Field.Store.YES));
        doc.add(new StoredField("file", file));
        doc.add(new StoredField("revision", digest));
        return doc;
    }

    private static Extracted extract(String name, byte[] bytes) throws IOException {
        int dot = name.lastIndexOf('.');
        var extension = dot > 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        var parser = switch (extension) {
            case "pdf" -> new PDFParser();
            case "docx" -> new OOXMLParser();
            case "txt" -> new TXTParser();
            default -> throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "支持 PDF、DOCX 和 UTF-8 TXT");
        };
        var context = new ParseContext();
        var pdf = new PDFParserConfig();
        pdf.setOcrStrategy(PDFParserConfig.OCR_STRATEGY.NO_OCR);
        context.set(PDFParserConfig.class, pdf);
        // Index the uploaded document itself. Do not pull text from embedded attachments.
        context.set(EmbeddedDocumentExtractor.class, new EmbeddedDocumentExtractor() {
            public boolean shouldParseEmbedded(Metadata metadata) { return false; }
            public void parseEmbedded(InputStream input, ContentHandler handler, Metadata metadata, boolean outputHtml) {}
        });
        var metadata = new Metadata();
        metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, name);
        var sink = new BodyContentHandler(200_000);
        try (var stream = new ByteArrayInputStream(bytes)) {
            if ("txt".equals(extension)) {
                var utf8 = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
                if (utf8.toString().indexOf(0) >= 0) throw new IOException("NUL byte in plain text");
                metadata.set(Metadata.CONTENT_ENCODING, "UTF-8");
                metadata.set(Metadata.CONTENT_TYPE, "text/plain; charset=UTF-8");
            }
            parser.parse(stream, sink, metadata, context);
            if ("docx".equals(extension) && !"application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                    .equals(metadata.get(Metadata.CONTENT_TYPE))) {
                throw new IOException("Office content was not recognized as DOCX");
            }
        } catch (IOException | TikaException | SAXException ex) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "文件无法解析或提取文本超过上限", ex);
        }
        return new Extracted(name, sink.toString());
    }

    private static List<String> segments(String text) {
        var chunks = new ArrayList<String>();
        for (String raw : text.split("\\R+")) {
            String paragraph = raw.strip();
            for (int start = 0; start < paragraph.length(); ) {
                int end = Math.min(paragraph.length(), start + SEGMENT_LENGTH);
                if (end < paragraph.length() && Character.isHighSurrogate(paragraph.charAt(end - 1))) end--;
                chunks.add(paragraph.substring(start, end).strip());
                start = end;
            }
        }
        return chunks.stream().filter(segment -> !segment.isEmpty()).toList();
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
