package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.entity.Document;
import com.halilsahin.stockautomation.repository.DocumentRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Map;

@Service
public class DocumentService {
    // Eski yüklemeler buradaydı (web kökü altında). Sadece okuma/silme için geriye dönük destek.
    private static final Path LEGACY_DIR = Paths.get("src/main/resources/static/images").toAbsolutePath().normalize();
    private static final Map<String, String> ALLOWED_TYPES = Map.of(
            "pdf", "application/pdf",
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "png", "image/png");

    private final DocumentRepository documentRepository;
    private final Path uploadDir;

    public DocumentService(DocumentRepository documentRepository,
                           @Value("${app.upload-dir:${user.home}/stock-automation-uploads}") String uploadDir) {
        this.documentRepository = documentRepository;
        this.uploadDir = Paths.get(uploadDir).toAbsolutePath().normalize();
    }

    /** Dosyayı web kökü dışındaki yükleme klasörüne kaydeder, saklanacak dosya adını döner. */
    public String saveDocument(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IOException("Dosya boş!");
        }
        String original = fileNameOnly(file.getOriginalFilename());
        if (contentTypeOf(original) == null) {
            throw new IOException("Sadece PDF, JPG, JPEG ve PNG dosyaları yüklenebilir: " + original);
        }
        Files.createDirectories(uploadDir);
        String fileName = System.currentTimeMillis() + "_" + original.replaceAll("[^\\p{L}\\p{N}._ -]", "_");
        file.transferTo(uploadDir.resolve(fileName));
        return fileName;
    }

    /** Kayıtlı yolu (yeni: dosya adı, eski: /images/ad) yükleme klasöründe, yoksa eski klasörde bulur. */
    public Path resolve(String storedPath) {
        String name = fileNameOnly(storedPath);
        Path path = uploadDir.resolve(name).normalize();
        if (!Files.exists(path)) {
            Path legacy = LEGACY_DIR.resolve(name).normalize();
            if (Files.exists(legacy)) {
                return legacy;
            }
        }
        return path;
    }

    /** Uzantıya göre izinli MIME tipi; izin verilmeyen türler için null. */
    public String contentTypeOf(String fileName) {
        String name = fileNameOnly(fileName).toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        return dot < 0 ? null : ALLOWED_TYPES.get(name.substring(dot + 1));
    }

    private static String fileNameOnly(String path) {
        if (path == null) {
            return "";
        }
        String name = path.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        return name.equals("..") || name.equals(".") ? "" : name;
    }

    public Document findById(Long id) {
        return documentRepository.findById(id).orElse(null);
    }

    public void deleteDocument(Long id) {
        Document document = findById(id);
        if (document != null) {
            try {
                // Dosyayı fiziksel olarak sil
                Files.deleteIfExists(resolve(document.getFilePath()));
                
                // Veritabanından sil
                documentRepository.deleteById(id);
            } catch (IOException e) {
                throw new RuntimeException("Belge silinirken hata oluştu", e);
            }
        }
    }
}
