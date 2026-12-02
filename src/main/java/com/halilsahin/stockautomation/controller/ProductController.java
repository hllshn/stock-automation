package com.halilsahin.stockautomation.controller;

import com.halilsahin.stockautomation.entity.Product;
import com.halilsahin.stockautomation.entity.Transaction;
import com.halilsahin.stockautomation.enums.UnitType;
import com.halilsahin.stockautomation.printing.PrinterService;
import com.halilsahin.stockautomation.repository.ProductRepository;
import com.halilsahin.stockautomation.repository.TransactionRepository;
import com.halilsahin.stockautomation.service.ProductService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Controller
@RequestMapping("/products")
public class ProductController {

    private static final int PAGE_SIZE = 20; // Sayfa başına gösterilecek ürün sayısı

    private final ProductRepository productRepository;
    private final ProductService productService;
    private final TransactionRepository transactionRepository;
    private final PrinterService printerService;
    private final String apiKey;

    @Autowired
    public ProductController(ProductRepository productRepository, ProductService productService,
                             TransactionRepository transactionRepository, PrinterService printerService,
                             @Value("${app.api-key:}") String apiKey) {
        this.productRepository = productRepository;
        this.productService = productService;
        this.transactionRepository = transactionRepository;
        this.printerService = printerService;
        this.apiKey = apiKey;
    }
    @PostMapping(value = "/check-barcode", produces = "application/json")
    @ResponseBody
    public Map<String, Object> checkBarcode(@RequestParam String barcode) {
        try {
            Map<String, Object> response = new HashMap<>();
            Product existingProduct = productService.findByBarcode(barcode);

            if (existingProduct != null) {
                response.put("exists", true);
                response.put("productId", existingProduct.getId());
            } else {
                response.put("exists", false);
            }

            return response;
        } catch (Exception e) {
            log.error("Barkod kontrolü sırasında hata oluştu: {}", barcode, e);
            Map<String, Object> errorResponse = new HashMap<>();
            errorResponse.put("error", e.getMessage());
            return errorResponse;
        }
    }

    @GetMapping(value = "/get-product-by-barcode", produces = "application/json")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getProductByBarcode(
            @RequestParam String barcode,
            @RequestParam(name = "api_key") String apiKey) {

        Map<String, Object> response = new HashMap<>();

        // API anahtarı app.api-key (APP_API_KEY) ile ayarlanır; boşsa uç nokta kapalıdır
        if (this.apiKey.isBlank() || !this.apiKey.equals(apiKey)) {
            response.put("error", "Geçersiz API anahtarı.");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(response);
        }

        Product product = productService.findByBarcode(barcode);
        if (product != null) {
            response.put("success", true);
            response.put("product", product);
        } else {
            response.put("success", false);
            response.put("message", "Ürün bulunamadı.");
        }

        return ResponseEntity.ok(response);
    }

    @PostMapping
    public String addProduct(@RequestParam String name,
                             @RequestParam(required = false) String barcode,
                             @RequestParam String description,
                             @RequestParam int stock,
                             @RequestParam UnitType unitType,
                             @RequestParam double price,
                             @RequestParam double purchasePrice,
                             @RequestParam(defaultValue = "0") int labelCopies,
                             RedirectAttributes redirectAttributes) {

        if (stock < 0) {
            redirectAttributes.addFlashAttribute("error", "Stok miktarı negatif olamaz.");
            return "redirect:/products";
        }

        if (labelCopies < 0 || labelCopies > 500) {
            redirectAttributes.addFlashAttribute("error", "Etiket adedi 0 ile 500 arasında olmalıdır.");
            return "redirect:/products";
        }

        // Barkodsuz ürün: mağaza içi barkod otomatik atanır
        barcode = barcode == null ? "" : barcode.trim();
        if (barcode.isEmpty()) {
            barcode = productService.nextInStoreBarcode();
        } else if (!barcode.matches("\\d{13}")) {
            redirectAttributes.addFlashAttribute("error",
                "Barkod numarası tam olarak 13 rakamdan oluşmalıdır! Barkodsuz ürün için alanı boş bırakın.");
            return "redirect:/products";
        }

        Product existingProduct = productService.findByBarcode(barcode);
        if (existingProduct != null) {
            redirectAttributes.addFlashAttribute("error",
                "Bu barkod zaten mevcut! Ürün düzenleme sayfasına yönlendiriliyorsunuz.");
            return "redirect:/products/edit/" + existingProduct.getId();
        }

        Product product = new Product();
        product.setName(name);
        product.setBarcode(barcode);
        product.setDescription(description);
        product.setStock(stock);
        product.setUnitType(unitType);
        product.setPrice(BigDecimal.valueOf(price));
        product.setPurchasePrice(BigDecimal.valueOf(purchasePrice));

        // Önce Product'ı kaydet
        product = productRepository.save(product);

        // Sonra Transaction'ı oluştur ve kaydet
        Transaction transaction = Transaction.createStockTransaction(
            product,
            stock,
            purchaseValue(product, stock)
        );
        transaction.setDescription(product.getName() + " ürününe " + stock + " adet stok girişi yapıldı");
        transactionRepository.save(transaction);

        redirectAttributes.addFlashAttribute("success", "Ürün başarıyla eklendi! Barkod: " + product.getBarcode());
        if (labelCopies > 0) {
            try {
                printerService.printProductLabel(product, labelCopies);
            } catch (Exception e) {
                // Yazıcı hatası ürünü geri almaz; etiket listeden tekrar basılabilir
                log.error("Etiket yazdırılamadı: {}", product.getId(), e);
                redirectAttributes.addFlashAttribute("warning", "Ürün kaydedildi ama etiket yazdırılamadı: " + e.getMessage());
            }
        }
        return "redirect:/products";
    }

    // /products ve /products/search aynı liste; keyword boşsa tüm ürünler
    @GetMapping({"", "/search"})
    public String showProductPage(
            @RequestParam(value = "keyword", required = false, defaultValue = "") String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "id") String sortBy,
            @RequestParam(defaultValue = "desc") String direction,
            Model model) {

        Sort sort = Sort.by(direction.equalsIgnoreCase("asc") ? Sort.Direction.ASC : Sort.Direction.DESC, sortBy);
        Pageable pageable = PageRequest.of(page, PAGE_SIZE, sort);

        Page<Product> productPage;
        if (keyword.isEmpty()) {
            productPage = productService.findAllPaged(pageable);
        } else {
            productPage = productRepository.searchProducts(keyword, pageable);
        }

        model.addAttribute("products", productPage.getContent());
        model.addAttribute("currentPage", page);
        model.addAttribute("totalPages", productPage.getTotalPages());
        model.addAttribute("totalItems", productPage.getTotalElements());
        model.addAttribute("keyword", keyword);
        model.addAttribute("sortBy", sortBy);
        model.addAttribute("direction", direction);

        return "products";
    }

    @GetMapping("/edit/{id}")
    public String showEditForm(@PathVariable("id") Long id, Model model, RedirectAttributes redirectAttributes) {
        try {
            Product product = productService.findById(id);
            model.addAttribute("product", product);
            return "edit-product"; // HTML dosyasının adı
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Ürün bulunamadı.");
            return "redirect:/products";
        }
    }


    @PostMapping("/update")
    public String updateProduct(@ModelAttribute("product") Product product, RedirectAttributes redirectAttributes) {
        try {
            // Barkod validasyonu
            if (product.getBarcode() == null ||
                product.getBarcode().length() != 13 ||
                !product.getBarcode().matches("\\d{13}")) {

                redirectAttributes.addFlashAttribute("error",
                    "Barkod numarası tam olarak 13 rakamdan oluşmalıdır!");
                return "redirect:/products/edit/" + product.getId();
            }

            Product existingProduct = productService.findById(product.getId());
            // Diğer alanları güncelle
            existingProduct.setName(product.getName());
            existingProduct.setBarcode(product.getBarcode());
            existingProduct.setStock(product.getStock());
            existingProduct.setPrice(product.getPrice());
            existingProduct.setPurchasePrice(product.getPurchasePrice());
            existingProduct.setDescription(product.getDescription());
            existingProduct.setUnitType(product.getUnitType());  // UnitType'ı güncelle

            productService.updateProduct(existingProduct);
            redirectAttributes.addFlashAttribute("success", "Ürün başarıyla güncellendi.");
        } catch (Exception e) {
            log.error("Ürün güncellenirken hata oluştu: {}", product.getId(), e);
            redirectAttributes.addFlashAttribute("error", "Ürün güncellenirken bir hata oluştu: " + e.getMessage());
        }
        return "redirect:/products";
    }



    @PostMapping("/delete/{id}")
    public String deleteProduct(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        try {
            productService.deleteById(id);
            redirectAttributes.addFlashAttribute("success", "Ürün başarıyla silindi.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Ürün silinirken bir hata oluştu.");
        }
        return "redirect:/products";
    }

    @GetMapping("/detail/{id}")
    public String getProductDetail(@PathVariable Long id, Model model) {
        Product product = productService.findById(id);
        if (product == null) {
            return "redirect:/transactions";
        }
        model.addAttribute("product", product);
        // Ürüne ait stok hareketlerini getir
        List<Transaction> transactions = transactionRepository.findByProductOrderByDateDesc(product);
        model.addAttribute("transactions", transactions);
        return "product-detail";
    }

    @PostMapping("/stock/add")
    public String addStock(@RequestParam Long productId, @RequestParam int quantity, RedirectAttributes redirectAttributes) {
        if (quantity <= 0) {
            redirectAttributes.addFlashAttribute("error", "Stok miktarı 0'dan büyük olmalıdır.");
            return "redirect:/products";
        }
        Product product = productService.findById(productId);
        product.setStock(product.getStock() + quantity);
        productService.save(product);

        Transaction transaction = Transaction.createStockTransaction(
            product,
            quantity,
            purchaseValue(product, quantity)
        );
        transaction.setDescription(product.getName() + " ürününe " + quantity + " adet stok girişi yapıldı");
        transactionRepository.save(transaction);
        return "redirect:/products";
    }

    // Barkod etiketi (XP-490B)
    @PostMapping("/{id}/label")
    public String printLabel(@PathVariable Long id, @RequestParam(defaultValue = "1") int copies,
                             RedirectAttributes redirectAttributes) {
        if (copies < 1 || copies > 500) {
            redirectAttributes.addFlashAttribute("error", "Etiket adedi 1 ile 500 arasında olmalıdır.");
            return "redirect:/products";
        }
        Product product = productService.findById(id);
        try {
            printerService.printProductLabel(product, copies);
            redirectAttributes.addFlashAttribute("success", product.getName() + " için " + copies + " etiket yazdırıldı.");
        } catch (Exception e) {
            log.error("Etiket yazdırılamadı: {}", id, e);
            redirectAttributes.addFlashAttribute("error", "Etiket yazdırılamadı: " + e.getMessage());
        }
        return "redirect:/products";
    }

    // Stok girişi alış fiyatı üzerinden değerlenir
    private BigDecimal purchaseValue(Product product, int quantity) {
        BigDecimal purchasePrice = product.getPurchasePrice() != null ? product.getPurchasePrice() : BigDecimal.ZERO;
        return purchasePrice.multiply(BigDecimal.valueOf(quantity));
    }

}
