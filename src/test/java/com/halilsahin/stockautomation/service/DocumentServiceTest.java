package com.halilsahin.stockautomation.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "app.upload-dir=${java.io.tmpdir}/stock-automation-test-uploads")
class DocumentServiceTest {

    @Autowired DocumentService documentService;
    @Value("${app.upload-dir}") String uploadDir;

    @Test
    void storesAllowedFilesOutsideWebRoot() throws IOException {
        String stored = documentService.saveDocument(
                new MockMultipartFile("f", "fatura.pdf", "application/pdf", new byte[]{1, 2, 3}));
        Path file = documentService.resolve(stored);
        assertTrue(Files.exists(file));
        assertTrue(file.startsWith(Paths.get(uploadDir).toAbsolutePath().normalize()));
        assertFalse(stored.startsWith("/images/"));
        Files.deleteIfExists(file);
    }

    @Test
    void rejectsDangerousTypes() {
        assertThrows(IOException.class, () -> documentService.saveDocument(
                new MockMultipartFile("f", "x.html", "text/html", "<script>".getBytes())));
        assertThrows(IOException.class, () -> documentService.saveDocument(
                new MockMultipartFile("f", "x.svg", "image/png", "<svg/>".getBytes())));
    }

    @Test
    void resolveCannotEscapeUploadDir() {
        Path p = documentService.resolve("/images/../../../etc/passwd");
        assertEquals("passwd", p.getFileName().toString());
        assertFalse(p.toString().contains(".."));
    }
}
