package com.halilsahin.stockautomation.controller;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.entity.Debt;
import com.halilsahin.stockautomation.entity.Transaction;
import com.halilsahin.stockautomation.enums.DebtDirection;
import com.halilsahin.stockautomation.enums.PaymentMethod;
import com.halilsahin.stockautomation.enums.TransactionType;
import com.halilsahin.stockautomation.repository.TransactionRepository;
import com.halilsahin.stockautomation.service.CustomerService;
import com.halilsahin.stockautomation.service.DebtService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Sade defterler, aynı sayfa iki yönde:
 * Veresiye Defteri (/debts) = müşteri bize borçlu; Tedarikçi Borçları (/debts/suppliers) = biz borçluyuz.
 */
@Controller
@RequestMapping("/debts")
public class VeresiyeController {

    /** Sayfa metinleri ve hangi hareket tipinin "borç" / "ödeme" sayıldığı. */
    public record Mode(DebtDirection direction, String base, String title, String icon,
                       String totalLabel, String countLabel, String party,
                       String payLabel, String payDone, String addLabel, String addDone, String noteHint,
                       String emptyText, TransactionType addType, TransactionType payType,
                       String otherHref, String otherLabel) {
    }

    static final Mode VERESIYE = new Mode(DebtDirection.RECEIVABLE, "/debts", "Veresiye Defteri", "fa-book",
            "Toplam açık veresiye", "Borçlu müşteri", "Müşteri",
            "Ödeme Al", "ödeme alındı", "Veresiye Yaz", "veresiye yazıldı", "Ne aldı? Örn. 2 ekmek, 1 süt",
            "Kimsenin veresiye borcu yok.", TransactionType.DEBT_OUT, TransactionType.DEBT_COLLECTION,
            "/debts/suppliers", "Tedarikçi Borçları");

    static final Mode SUPPLIERS = new Mode(DebtDirection.PAYABLE, "/debts/suppliers", "Tedarikçi Borçları", "fa-truck",
            "Toplam borcumuz", "Borçlu olduğumuz", "Tedarikçi",
            "Ödeme Yap", "ödeme yapıldı", "Borç Ekle", "borç eklendi", "Ne aldık? Örn. fatura no, mal",
            "Hiçbir tedarikçiye borcumuz yok.", TransactionType.DEBT_IN, TransactionType.DEBT_PAYMENT,
            "/debts", "Veresiye Defteri");

    private final DebtService debtService;
    private final CustomerService customerService;
    private final TransactionRepository transactionRepository;

    public VeresiyeController(DebtService debtService, CustomerService customerService,
                              TransactionRepository transactionRepository) {
        this.debtService = debtService;
        this.customerService = customerService;
        this.transactionRepository = transactionRepository;
    }

    private static Mode mode(DebtDirection direction) {
        return direction == DebtDirection.PAYABLE ? SUPPLIERS : VERESIYE;
    }

    @GetMapping
    public String veresiye(Model model) {
        return ledger(VERESIYE, model);
    }

    @GetMapping("/suppliers")
    public String suppliers(Model model) {
        return ledger(SUPPLIERS, model);
    }

    @GetMapping("/customer/{id}")
    public String veresiyeBook(@PathVariable Long id, Model model) {
        return book(VERESIYE, id, model);
    }

    @GetMapping("/suppliers/{id}")
    public String supplierBook(@PathVariable Long id, Model model) {
        return book(SUPPLIERS, id, model);
    }

    private String ledger(Mode mode, Model model) {
        List<DebtService.VeresiyeRow> rows = debtService.ledger(mode.direction());
        model.addAttribute("mode", mode);
        model.addAttribute("rows", rows);
        model.addAttribute("totalOpen", rows.stream().map(DebtService.VeresiyeRow::open).reduce(BigDecimal.ZERO, BigDecimal::add));
        model.addAttribute("overdueCount", rows.stream().filter(DebtService.VeresiyeRow::overdue).count());
        model.addAttribute("customers", customerService.getAllCustomers());
        model.addAttribute("paymentMethods", PaymentMethod.values());
        model.addAttribute("defaultDueDate", LocalDate.now().plusDays(30));
        return "veresiye";
    }

    private String book(Mode mode, Long id, Model model) {
        Customer customer = customerService.findCustomerById(id);
        if (customer == null) {
            return "redirect:" + mode.base();
        }
        List<Debt> open = debtService.openDebts(id, mode.direction());
        List<Transaction> history = transactionRepository.findByCustomerOrderByDateDesc(customer).stream()
                .filter(t -> t.getType() == mode.addType() || t.getType() == mode.payType())
                .toList();
        model.addAttribute("mode", mode);
        model.addAttribute("customer", customer);
        model.addAttribute("open", open);
        model.addAttribute("openTotal", open.stream().map(Debt::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        model.addAttribute("history", history);
        model.addAttribute("paymentMethods", PaymentMethod.values());
        model.addAttribute("defaultDueDate", LocalDate.now().plusDays(30));
        model.addAttribute("now", LocalDateTime.now());
        return "veresiye-customer";
    }

    @PostMapping("/veresiye/add")
    public String add(@RequestParam Long customerId,
                      @RequestParam(defaultValue = "RECEIVABLE") DebtDirection direction,
                      @RequestParam BigDecimal amount,
                      @RequestParam(required = false) String note,
                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueDate,
                      @RequestParam(defaultValue = "list") String back,
                      RedirectAttributes redirectAttributes) {
        Mode mode = mode(direction);
        try {
            debtService.addOpenDebt(customerId, direction, amount, note, dueDate);
            redirectAttributes.addFlashAttribute("success", amount + " TL " + mode.addDone() + ".");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return back(mode, back, customerId);
    }

    @PostMapping("/veresiye/collect")
    public String settle(@RequestParam Long customerId,
                         @RequestParam(defaultValue = "RECEIVABLE") DebtDirection direction,
                         @RequestParam BigDecimal amount,
                         @RequestParam(defaultValue = "CASH") PaymentMethod paymentMethod,
                         @RequestParam(defaultValue = "list") String back,
                         RedirectAttributes redirectAttributes) {
        Mode mode = mode(direction);
        try {
            debtService.settle(customerId, direction, amount, paymentMethod);
            redirectAttributes.addFlashAttribute("success", amount + " TL " + mode.payDone() + ".");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return back(mode, back, customerId);
    }

    private static String back(Mode mode, String back, Long customerId) {
        if (!"customer".equals(back)) {
            return "redirect:" + mode.base();
        }
        return mode == SUPPLIERS ? "redirect:/debts/suppliers/" + customerId : "redirect:/debts/customer/" + customerId;
    }
}
