package com.halilsahin.stockautomation.controller;

import com.halilsahin.stockautomation.constants.Constants;
import com.halilsahin.stockautomation.entity.*;
import com.halilsahin.stockautomation.enums.DebtDirection;
import com.halilsahin.stockautomation.enums.DebtType;
import com.halilsahin.stockautomation.enums.PaymentMethod;
import com.halilsahin.stockautomation.service.*;
import com.halilsahin.stockautomation.util.DebtExcelExporter;
import com.halilsahin.stockautomation.util.DebtPDFExporter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletResponse;
import com.itextpdf.text.DocumentException;

@Controller
@RequestMapping("/debts")
public class DebtController {

    private final DebtService debtService;
    private final ProductService productService;
    private final CustomerService customerService;
    private final DocumentService documentService;

    @Autowired
    public DebtController(DebtService debtService, ProductService productService, CustomerService customerService, DocumentService documentService) {
        this.debtService = debtService;
        this.productService = productService;
        this.customerService = customerService;
        this.documentService = documentService;
    }

    // Borçları listeleme
    // Detaylı liste (taksit, belge, tedarikçi borçları, filtreler). Sade veresiye defteri: VeresiyeController
    @GetMapping("/all")
    public String getAllDebts(
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false, defaultValue = "desc") String direction,
            Model model) {
        List<Debt> debts;
        if (sortBy != null && !sortBy.isEmpty()) {
            debts = debtService.getAllDebtsSorted(sortBy, direction);
        } else {
            debts = debtService.getAllDebts();
        }

        model.addAttribute("debts", debts);
        model.addAttribute("customers", customerService.getAllCustomers());
        model.addAttribute("products", productService.findAll());
        model.addAttribute("stats", debtService.getDebtStatistics());
        model.addAttribute("sortBy", sortBy);
        model.addAttribute("direction", direction);
        return "debts";
    }

    // Borç Filtreleme
    @GetMapping("/filter")
    public String filterDebts(
            @RequestParam(required = false) Long customerId,
            @RequestParam(required = false) String direction,
            @RequestParam(required = false) String debtType,
            @RequestParam(required = false) Boolean paid,
            @RequestParam(required = false) String dateRange,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            @RequestParam(required = false, defaultValue = "dueDate") String sortBy,
            @RequestParam(required = false, defaultValue = "desc") String sortDirection,
            Model model) {
        
        // İstatistikleri al
        Map<String, Object> stats = debtService.getDebtStatistics();
        
        // Filtreleme servis metodunu çağır
        List<Debt> filteredDebts = debtService.filterDebts(
            customerId, direction, debtType, paid, 
            dateRange, startDate, endDate, 
            sortBy, sortDirection
        );
        
        // Model'e verileri ekle
        model.addAttribute("debts", filteredDebts);
        model.addAttribute("customers", customerService.getAllCustomers());
        model.addAttribute("products", productService.findAll());
        model.addAttribute("stats", stats);
        
        // Filtreleme parametrelerini geri gönder
        model.addAttribute("customerId", customerId);
        model.addAttribute("direction", direction);
        model.addAttribute("debtType", debtType);
        model.addAttribute("paid", paid);
        model.addAttribute("dateRange", dateRange);
        model.addAttribute("startDate", startDate);
        model.addAttribute("endDate", endDate);
        model.addAttribute("sortBy", sortBy);
        model.addAttribute("sortDirection", sortDirection);
        
        return "debts";
    }

    // Ödeme işlemi
    @PostMapping("/pay/{id}")
    public String payDebt(@PathVariable Long id, 
                     @RequestParam PaymentMethod paymentMethod,
                     @RequestParam BigDecimal amount,
                     RedirectAttributes redirectAttributes) {
        try {
            debtService.payDebt(id, paymentMethod, amount);
            redirectAttributes.addFlashAttribute("success", "Ödeme kaydedildi");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return "redirect:/debts/payment/" + id;
        }
        return "redirect:/debts/all";
    }

    // ÖDEME EKRANI: payment.html (Ödeme yapmak için ayrı ekran)
    @GetMapping("/payment/{id}")
    public String showPaymentForm(@PathVariable Long id, Model model) {
        Debt debt = debtService.findDebtById(id);
        model.addAttribute("debt", debt);
        return "payments";
    }

    // Taksit ödeme işlemi
    @PostMapping("/pay-installment/{id}")
    public String payInstallment(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        Installment installment = debtService.findInstallmentById(id);
        Long debtId = installment.getDebt().getId();
        try {
            debtService.payInstallment(id);
            redirectAttributes.addFlashAttribute("success", "Taksit ödendi");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/debts/payment/" + debtId;
    }

    @GetMapping("/document/{id}")
    public ResponseEntity<Resource> viewDocument(@PathVariable Long id) {
        return serveDocument(id, true);
    }

    // Belgeler sadece giriş yapmış kullanıcıya, izinli tipte ve doğru Content-Type ile sunulur
    private ResponseEntity<Resource> serveDocument(Long id, boolean inline) {
        Document document = documentService.findById(id);
        if (document == null) {
            return ResponseEntity.notFound().build();
        }
        Path path = documentService.resolve(document.getFilePath());
        if (!Files.isReadable(path)) {
            return ResponseEntity.notFound().build();
        }
        String contentType = documentService.contentTypeOf(path.getFileName().toString());
        if (contentType == null) {
            // Eski, izin listesinde olmayan dosyalar (ör. .svg/.html) tarayıcıda çalışmasın: sadece indirme
            contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE;
            inline = false;
        }
        String fileName = document.getFileName() != null ? document.getFileName() : path.getFileName().toString();
        ContentDisposition disposition = (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(fileName, StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(new FileSystemResource(path));
    }

    private void attachDocument(Debt debt, MultipartFile file) throws IOException {
        Document document = new Document();
        String filePath = documentService.saveDocument(file);
        String contentType = documentService.contentTypeOf(filePath);
        document.setFileName(file.getOriginalFilename());
        document.setFilePath(filePath);
        document.setFileType(contentType);
        document.setFileSize(file.getSize() / 1024); // KB cinsinden
        document.setContentType(contentType);
        document.setDebt(debt);
        debt.getDocuments().add(document);
    }

    @GetMapping("/document/download/{id}")
    public ResponseEntity<Resource> downloadDocument(@PathVariable Long id) {
        return serveDocument(id, false);
    }

    @GetMapping("/edit/{id}")
    public String showEditForm(@PathVariable Long id, Model model) {
        Debt debt = debtService.findDebtById(id);
        if (debt == null) {
            return "redirect:/debts/all";
        }
        
        model.addAttribute("debt", debt);
        model.addAttribute("customers", customerService.getAllCustomers());
        return "edit-debt";
    }

    @PostMapping("/edit/{id}")
    public String updateDebt(@PathVariable Long id,
                            @RequestParam Long customerId,
                            @RequestParam DebtDirection direction,
                            @RequestParam BigDecimal amount,
                            @RequestParam String dueDate,
                            @RequestParam DebtType debtType,
                            @RequestParam(required = false) MultipartFile[] files,
                            RedirectAttributes redirectAttributes) {
        Debt debt = debtService.findDebtById(id);
        Customer customer = customerService.findCustomerById(customerId);
        if (customer == null) {
            redirectAttributes.addFlashAttribute("error", "Müşteri bulunamadı");
            return "redirect:/debts/edit/" + id;
        }

        // Temel bilgileri güncelle (tutar = kalan tutar; ödenen kısım korunur)
        try {
            debtService.changeRemainingAmount(debt, amount);
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return "redirect:/debts/edit/" + id;
        }
        Customer previousCustomer = debt.getCustomer();
        debt.setCustomer(customer);
        debt.setDirection(direction);
        debt.setDueDate(LocalDateTime.parse(dueDate));
        debt.setDebtType(debtType);

        // Yeni belgeler ekle
        if (files != null && files.length > 0) {
            for (MultipartFile file : files) {
                if (!file.isEmpty()) {
                    try {
                        attachDocument(debt, file);
                    } catch (IOException e) {
                        redirectAttributes.addFlashAttribute("error", "Belge yüklenirken hata oluştu: " + e.getMessage());
                    }
                }
            }
        }

        debtService.updateDebt(debt, previousCustomer); // hareket kaydı yazmaz (çift DEBT_IN/OUT olmasın)
        return "redirect:/debts/all";
    }

    @PostMapping("/document/delete/{docId}")
    public String deleteDocument(@PathVariable Long docId) {
        Document document = documentService.findById(docId);
        if (document != null) {
            Long debtId = document.getDebt().getId();
            documentService.deleteDocument(docId);
            return "redirect:/debts/edit/" + debtId;
        }
        return "redirect:/debts/all";
    }

    @GetMapping("/export/pdf")
    public void exportToPDF(HttpServletResponse response) throws IOException, DocumentException {
        response.setContentType("application/pdf");
        String headerKey = "Content-Disposition";
        String headerValue = "attachment; filename=borçlar_" + 
            LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm")) + ".pdf";
        response.setHeader(headerKey, headerValue);

        List<Debt> debts = debtService.getAllDebts();
        DebtPDFExporter exporter = new DebtPDFExporter(debts);
        exporter.export(response);
    }

    @GetMapping("/export/excel")
    public void exportToExcel(HttpServletResponse response) throws IOException {
        response.setContentType("application/octet-stream");
        String headerKey = "Content-Disposition";
        String headerValue = "attachment; filename=borçlar_" + 
            LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm")) + ".xlsx";
        response.setHeader(headerKey, headerValue);

        List<Debt> debts = debtService.getAllDebts();
        DebtExcelExporter exporter = new DebtExcelExporter(debts);
        exporter.export(response);
    }

    // Borç detay sayfası
    @GetMapping("/detail/{id}")
    public String getDebtDetail(@PathVariable Long id, Model model) {
        Debt debt = debtService.findDebtById(id);
        if (debt == null) {
            return "redirect:/transactions";
        }
        
        model.addAttribute("debt", debt);
        return "debt-detail"; // debt-detail.html oluşturmamız gerekecek
    }

}
