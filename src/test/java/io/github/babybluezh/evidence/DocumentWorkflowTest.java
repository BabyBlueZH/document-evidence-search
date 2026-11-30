package io.github.babybluezh.evidence;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class DocumentWorkflowTest {
    @TempDir Path index;

    private MockMvc browser() throws Exception {
        return MockMvcBuilders.standaloneSetup(new DocumentController(new DocumentLibrary(index))).build();
    }

    @Test
    void replaysAndAtomicallyReplacesARevision() throws Exception {
        var api = browser();
        var oldRevision = "返修手册。收到配件后提交旧版保修编号。".getBytes(StandardCharsets.UTF_8);
        send(api, "warranty", "policy.txt", oldRevision).andExpect(status().isOk())
                .andExpect(jsonPath("$.unchanged").value(false));
        send(api, "warranty", "policy.txt", oldRevision).andExpect(status().isOk())
                .andExpect(jsonPath("$.unchanged").value(true));
        send(api, "warranty", "bad.pdf", "invalid file".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isUnprocessableEntity());
        // Reopen all index handles to verify committed evidence is still readable.
        browser().perform(get("/api/search").param("q", "旧版")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].file").value("policy.txt"))
                .andExpect(jsonPath("$[0].segment").value(1))
                .andExpect(jsonPath("$[0].revision").isString());

        var newRevision = "返修手册。新版要求扫描序列号。".getBytes(StandardCharsets.UTF_8);
        send(api, "warranty", "policy-next.txt", newRevision).andExpect(status().isOk());
        browser().perform(get("/api/search").param("q", "旧版")).andExpect(jsonPath("$.length()").value(0));
        browser().perform(get("/api/search").param("q", "扫描序列号"))
                .andExpect(jsonPath("$[0].file").value("policy-next.txt"));
    }

    @Test
    void parsesRealPdfAndDocxBytes() throws Exception {
        var api = browser();
        try (var pdf = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            var page = new PDPage();
            pdf.addPage(page);
            try (var content = new PDPageContentStream(pdf, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(48, 720);
                content.showText("Return shipments are inspected before reimbursement.");
                content.endText();
            }
            pdf.save(bytes);
            send(api, "returns", "returns.pdf", bytes.toByteArray()).andExpect(status().isOk());
        }
        try (var doc = new XWPFDocument(); var bytes = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("收货异常需要提供签收记录。");
            doc.write(bytes);
            send(api, "delivery", "delivery.docx", bytes.toByteArray()).andExpect(status().isOk());
        }
        api.perform(get("/api/search").param("q", "shipments inspected"))
                .andExpect(jsonPath("$[0].file").value("returns.pdf"));
        api.perform(get("/api/search").param("q", "签收记录"))
                .andExpect(jsonPath("$[0].source").value("delivery"));
    }

    private ResultActions send(MockMvc api, String source, String name, byte[] data) throws Exception {
        return api.perform(multipart("/api/documents")
                .file(new MockMultipartFile("file", name, "application/octet-stream", data))
                .param("source", source));
    }
}
