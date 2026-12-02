package com.halilsahin.stockautomation.controller;

import com.halilsahin.stockautomation.entity.Product;
import com.halilsahin.stockautomation.printing.PrinterService;
import com.halilsahin.stockautomation.repository.ProductRepository;
import com.halilsahin.stockautomation.service.ProductService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Etiket ekranı: ürün seç, ürün etiketi (4'lü rulo) ya da raf etiketi bas. */
@Slf4j
@Controller
@RequestMapping("/labels")
public class LabelController {

    private static final int PAGE_SIZE = 20;

    private final ProductRepository productRepository;
    private final ProductService productService;
    private final PrinterService printerService;

    public LabelController(ProductRepository productRepository, ProductService productService,
                           PrinterService printerService) {
        this.productRepository = productRepository;
        this.productService = productService;
        this.printerService = printerService;
    }

    @GetMapping
    public String labels(@RequestParam(defaultValue = "") String keyword,
                         @RequestParam(defaultValue = "0") int page,
                         Model model) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), PAGE_SIZE, Sort.by(Sort.Direction.DESC, "id"));
        String k = keyword.trim();
        Page<Product> products = k.isEmpty()
                ? productService.findAllPaged(pageable)
                : productRepository.searchProducts(k, pageable);
        model.addAttribute("products", products.getContent());
        model.addAttribute("currentPage", products.getNumber());
        model.addAttribute("totalPages", products.getTotalPages());
        model.addAttribute("keyword", k);
        return "labels";
    }

    @PostMapping("/{id}/print")
    public String print(@PathVariable Long id,
                        @RequestParam String type,
                        @RequestParam(defaultValue = "1") int copies,
                        @RequestParam(defaultValue = "") String keyword,
                        @RequestParam(defaultValue = "0") int page,
                        RedirectAttributes redirectAttributes) {
        redirectAttributes.addAttribute("keyword", keyword);
        redirectAttributes.addAttribute("page", page);
        boolean shelf = "shelf".equals(type);
        if (!shelf && !"product".equals(type)) {
            redirectAttributes.addFlashAttribute("error", "Bilinmeyen etiket türü: " + type);
            return "redirect:/labels";
        }
        if (copies < 1 || copies > 500) {
            redirectAttributes.addFlashAttribute("error", "Etiket adedi 1 ile 500 arasında olmalıdır.");
            return "redirect:/labels";
        }
        Product product = productService.findById(id);
        try {
            if (shelf) {
                printerService.printShelfLabel(product, copies);
                redirectAttributes.addFlashAttribute("success",
                        product.getName() + " için " + copies + " raf etiketi yazdırıldı.");
            } else {
                printerService.printProductLabel(product, copies);
                int labels = (copies + 3) / 4 * 4;
                redirectAttributes.addFlashAttribute("success",
                        product.getName() + " için " + labels + " ürün etiketi yazdırıldı (4'lü sıra).");
            }
        } catch (Exception e) {
            log.error("Etiket yazdırılamadı: {} ({})", id, type, e);
            redirectAttributes.addFlashAttribute("error", "Etiket yazdırılamadı: " + e.getMessage());
        }
        return "redirect:/labels";
    }
}
