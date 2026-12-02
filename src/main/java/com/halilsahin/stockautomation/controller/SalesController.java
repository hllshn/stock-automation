package com.halilsahin.stockautomation.controller;

import com.halilsahin.stockautomation.constants.Constants;
import com.halilsahin.stockautomation.entity.Sale;
import com.halilsahin.stockautomation.entity.SaleItem;
import com.halilsahin.stockautomation.printing.PrinterService;
import com.halilsahin.stockautomation.printing.ReceiptData;
import com.halilsahin.stockautomation.service.CustomerService;
import com.halilsahin.stockautomation.service.SaleService;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Controller
@RequestMapping("/sales")
public class SalesController {
    private static final String CART = "saleCart";

    private final SaleService saleService;
    private final CustomerService customerService;
    private final PrinterService printerService;

    @Autowired
    public SalesController(SaleService saleService,
                         CustomerService customerService,
                         PrinterService printerService) {
        this.saleService = saleService;
        this.customerService = customerService;
        this.printerService = printerService;
    }

    // Sepet her kullanıcı oturumuna özeldir (singleton controller alanı değil)
    @SuppressWarnings("unchecked")
    private List<SaleItem> cart(HttpSession session) {
        List<SaleItem> cart = (List<SaleItem>) session.getAttribute(CART);
        if (cart == null) {
            cart = new ArrayList<>();
            session.setAttribute(CART, cart);
        }
        return cart;
    }

    private BigDecimal total(List<SaleItem> cart) {
        return cart.stream()
            .map(SaleItem::getSubtotal)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @GetMapping("/detail/{id}")
    public String getSaleDetail(@PathVariable Long id, Model model) {
        Sale sale = saleService.findById(id);
        if (sale == null) {
            return "redirect:/transactions";
        }
        model.addAttribute("sale", sale);
        return "sale-detail";
    }

    // Satış Sayfasını Görüntüleme
    @GetMapping
    public String showSalesPage(HttpSession session, Model model) {
        List<SaleItem> cart = cart(session);
        model.addAttribute(Constants.SALE_ITEMS, cart);
        model.addAttribute(Constants.TOTAL, total(cart));
        model.addAttribute("customers", customerService.getAllCustomers());
        return Constants.SALES;
    }

    // Sepete Ürün Ekleme
    @PostMapping
    public String addItemToSale(@RequestParam String barcode, @RequestParam int quantity,
                                HttpSession session, RedirectAttributes redirectAttributes) {
        List<SaleItem> cart = cart(session);
        synchronized (cart) {
            try {
                SaleItem saleItem = saleService.addItemToSale(barcode, quantity, cart);
                // Yeni ya da mevcut ürünü listenin en üstüne taşı
                cart.remove(saleItem);
                cart.add(0, saleItem);
            } catch (Exception e) {
                redirectAttributes.addFlashAttribute("error", e.getMessage());
            }
        }
        return "redirect:/sales";
    }

    @PostMapping("/updateQuantity")
    public String updateQuantity(@RequestParam String barcode, @RequestParam int quantity,
                                 HttpSession session, RedirectAttributes redirectAttributes) {
        List<SaleItem> cart = cart(session);
        synchronized (cart) {
            try {
                saleService.updateItemQuantity(barcode, quantity, cart);
            } catch (Exception e) {
                redirectAttributes.addFlashAttribute("error", e.getMessage());
            }
        }
        return "redirect:/sales";
    }

    @PostMapping("/item/{barcode}")
    public String removeItemFromSale(@PathVariable String barcode, HttpSession session) {
        List<SaleItem> cart = cart(session);
        synchronized (cart) {
            cart.removeIf(item -> item.getProduct().getBarcode().equals(barcode));
        }
        return "redirect:/sales";
    }

    // Satışı Tamamlama: tutar sunucuda hesaplanır, istemciden yalnızca iskonto oranı alınır
    @PostMapping("/complete")
    public String completeSale(
            @RequestParam(defaultValue = "0") BigDecimal discountRate,
            HttpSession session,
            RedirectAttributes redirectAttributes) {
        List<SaleItem> cart = cart(session);
        synchronized (cart) {
            try {
                Sale sale = saleService.completeSale(cart, discountRate);
                cart.clear();
                redirectAttributes.addFlashAttribute("lastSaleId", sale.getId());
                redirectAttributes.addFlashAttribute("success", "Satış tamamlandı. Tutar: " + sale.getFinalTotal() + " TL");
                printReceipt(sale, redirectAttributes);
            } catch (Exception e) {
                redirectAttributes.addFlashAttribute("error", "Satış tamamlanamadı: " + e.getMessage());
            }
        }
        return "redirect:/sales";
    }

    @PostMapping("/detail/{id}/print-receipt")
    public String reprintReceipt(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        Sale sale = saleService.findById(id);
        if (sale == null) {
            return "redirect:/transactions";
        }
        if (printReceipt(sale, redirectAttributes)) {
            redirectAttributes.addFlashAttribute("success", "Fiş yazdırıldı.");
        }
        return "redirect:/sales/detail/" + id;
    }

    // Yazıcı hatası satışı asla geri almaz; sadece uyarı gösterilir
    private boolean printReceipt(Sale sale, RedirectAttributes redirectAttributes) {
        try {
            printerService.printReceipt(ReceiptData.from(sale, printerService.getShopName()));
            return true;
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("warning", "Fiş yazdırılamadı: " + e.getMessage());
            return false;
        }
    }

    // Sepeti Temizleme
    @PostMapping("/reset")
    public String resetSale(HttpSession session) {
        List<SaleItem> cart = cart(session);
        synchronized (cart) {
            cart.clear();
        }
        return "redirect:/sales";
    }

    @PostMapping("/transfer-to-debt")
    public String transferToDebt(@RequestParam Long customerId,
                                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueDate,
                                 HttpSession session,
                                 RedirectAttributes redirectAttributes) {
        List<SaleItem> cart = cart(session);
        synchronized (cart) {
            try {
                saleService.transferToDebt(cart, customerId, dueDate);
                cart.clear();
                redirectAttributes.addFlashAttribute("success", "Sepet müşteri bakiyesine aktarıldı.");
            } catch (Exception e) {
                redirectAttributes.addFlashAttribute("error", "İşlem başarısız: " + e.getMessage());
            }
        }
        return "redirect:/sales";
    }
}
