package io.github.babybluezh.evidence;

import java.io.IOException;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
class DocumentController {
    private final DocumentLibrary library;

    DocumentController(DocumentLibrary library) {
        this.library = library;
    }

    @PostMapping("/documents")
    DocumentLibrary.ImportResult importFile(@RequestParam("source") String source, @RequestParam("file") MultipartFile file)
            throws IOException {
        return library.importFile(source, file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping("/search")
    List<DocumentLibrary.Hit> search(@RequestParam("q") String query) throws IOException {
        return library.search(query);
    }
}
