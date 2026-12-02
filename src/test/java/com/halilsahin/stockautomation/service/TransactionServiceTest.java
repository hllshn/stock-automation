package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.entity.Debt;
import com.halilsahin.stockautomation.entity.Product;
import com.halilsahin.stockautomation.entity.Sale;
import com.halilsahin.stockautomation.entity.SaleItem;
import com.halilsahin.stockautomation.entity.Transaction;
import com.halilsahin.stockautomation.enums.DebtDirection;
import com.halilsahin.stockautomation.enums.DebtType;
import com.halilsahin.stockautomation.enums.PaymentMethod;
import com.halilsahin.stockautomation.enums.TransactionType;
import com.halilsahin.stockautomation.repository.ProductRepository;
import com.halilsahin.stockautomation.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class TransactionServiceTest {

    @Autowired TransactionService transactionService;
    @Autowired TransactionRepository transactionRepository;
    @Autowired CustomerService customerService;
    @Autowired DebtService debtService;
    @Autowired SaleService saleService;
    @Autowired ProductRepository productRepository;

    private void row(TransactionType type, String amount) {
        Transaction t = new Transaction();
        t.setType(type);
        t.setAmount(new BigDecimal(amount));
        t.setDate(LocalDateTime.now());
        transactionRepository.save(t);
    }

    @Test
    void dailyTotalCountsOnlySales() {
        transactionRepository.deleteAll();
        row(TransactionType.SALE, "100.00");
        row(TransactionType.SALE, "25.50");
        row(TransactionType.STOCK_IN, "1000.00");
        row(TransactionType.DEBT_IN, "300.00");
        assertEquals(0, new BigDecimal("125.50").compareTo(transactionService.calculateDailyTotal()));
    }

    private Transaction only(TransactionType type) {
        List<Transaction> rows = transactionRepository.findAll().stream().filter(t -> t.getType() == type).toList();
        assertEquals(1, rows.size(), type.name());
        return rows.get(0);
    }

    // Defter satırlarının tipi, tutarı, bağlantıları ve açıklama metni sabit kalmalı
    @Test
    void ledgerRowsKeepTypeAmountLinksAndDescription() {
        transactionRepository.deleteAll();

        Customer c = new Customer();
        c.setFirstName("Ali");
        c.setLastName("Veli");
        c.setPhoneNumber("5551112233");
        c = customerService.save(c);
        Transaction add = only(TransactionType.CUSTOMER_ADD);
        assertEquals("Yeni Müşteri Kaydı - Ali Veli (5551112233)", add.getDescription());
        assertEquals(0, BigDecimal.ZERO.compareTo(add.getAmount()));
        assertEquals(c, add.getCustomer());

        c.setLastName("Yeni");
        customerService.save(c);
        assertEquals("Müşteri Bilgileri Güncellendi - Ali Yeni (5551112233)",
                only(TransactionType.CUSTOMER_UPDATE).getDescription());

        Debt d = new Debt();
        d.setCustomer(c);
        d.setAmount(new BigDecimal("100.50"));
        d.setDirection(DebtDirection.PAYABLE);
        d.setDebtType(DebtType.CASH);
        d.setDueDate(LocalDateTime.now().plusDays(5));
        d = debtService.addDebt(d);
        Transaction in = only(TransactionType.DEBT_IN);
        assertEquals("Borç Alındı - Ali Yeni - " + String.format("%.2f TL", new BigDecimal("100.50"))
                + " (Nakit)", in.getDescription());
        assertEquals(0, new BigDecimal("100.50").compareTo(in.getAmount()));
        assertEquals(d, in.getDebt());
        assertEquals(c, in.getCustomer());
        assertEquals(0, BigDecimal.ZERO.compareTo(in.getPreviousBalance()));
        assertEquals(0, new BigDecimal("100.50").compareTo(in.getNewBalance()));

        debtService.payDebt(d.getId(), PaymentMethod.CASH, new BigDecimal("40"));
        Transaction pay = only(TransactionType.DEBT_PAYMENT);
        assertEquals("Borç Ödendi - Ali Yeni - " + String.format("%.2f TL", new BigDecimal("40.00"))
                + " (Nakit)", pay.getDescription());
        assertEquals(0, new BigDecimal("40").compareTo(pay.getAmount()));
        assertEquals(d, pay.getDebt());
        assertEquals(c, pay.getCustomer());
        assertEquals(0, new BigDecimal("100.50").compareTo(pay.getPreviousBalance()));
        assertEquals(0, new BigDecimal("60.50").compareTo(pay.getNewBalance()));

        Product p = new Product();
        p.setBarcode("8690000000017");
        p.setName("Kalem");
        p.setStock(10);
        p.setPrice(new BigDecimal("12.50"));
        p.setPurchasePrice(new BigDecimal("5.00"));
        productRepository.save(p);
        List<SaleItem> cart = new ArrayList<>();
        cart.add(saleService.addItemToSale(p.getBarcode(), 2, cart));
        Sale sale = saleService.completeSale(cart, new BigDecimal("10"));
        Transaction saleRow = only(TransactionType.SALE);
        assertEquals("Satılan Ürünler: 2 Adet Kalem" + String.format(" (Toplam %%%.1f iskonto uygulandı)", 10.0),
                saleRow.getDescription());
        assertEquals(0, new BigDecimal("22.50").compareTo(saleRow.getAmount()));
        assertEquals(sale, saleRow.getSale());
    }
}
