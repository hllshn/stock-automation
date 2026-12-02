package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.entity.Debt;
import com.halilsahin.stockautomation.entity.Product;
import com.halilsahin.stockautomation.entity.Sale;
import com.halilsahin.stockautomation.entity.SaleItem;
import com.halilsahin.stockautomation.exception.InsufficientStockException;
import com.halilsahin.stockautomation.repository.CustomerRepository;
import com.halilsahin.stockautomation.repository.DebtRepository;
import com.halilsahin.stockautomation.repository.ProductRepository;
import com.halilsahin.stockautomation.repository.SaleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class SaleServiceMoneyTest {

    private static final AtomicLong SEQ = new AtomicLong(1_000_000_000_000L);

    @Autowired SaleService saleService;
    @Autowired ProductRepository productRepository;
    @Autowired SaleRepository saleRepository;
    @Autowired CustomerRepository customerRepository;
    @Autowired DebtRepository debtRepository;

    private Product product(String price, int stock) {
        Product p = new Product();
        p.setBarcode(String.valueOf(SEQ.incrementAndGet()));
        p.setName("Ürün " + p.getBarcode());
        p.setStock(stock);
        p.setPrice(new BigDecimal(price));
        p.setPurchasePrice(new BigDecimal("1.00"));
        return productRepository.save(p);
    }

    private List<SaleItem> cart(Product p, int qty) {
        List<SaleItem> cart = new ArrayList<>();
        cart.add(saleService.addItemToSale(p.getBarcode(), qty, cart));
        return cart;
    }

    private int stockOf(Product p) {
        return productRepository.findById(p.getId()).orElseThrow().getStock();
    }

    @Test
    void staleCartCannotOversell() {
        Product p = product("10.00", 10);
        List<SaleItem> cart = cart(p, 5);

        // another till sells 8 meanwhile
        Product fresh = productRepository.findById(p.getId()).orElseThrow();
        fresh.setStock(2);
        productRepository.save(fresh);

        long salesBefore = saleRepository.count();
        assertThrows(InsufficientStockException.class, () -> saleService.completeSale(cart, BigDecimal.ZERO));
        assertEquals(2, stockOf(p));
        assertEquals(salesBefore, saleRepository.count());
    }

    @Test
    void saleDoesNotRevertConcurrentPriceEditOrStock() {
        Product p = product("10.00", 10);
        List<SaleItem> cart = cart(p, 3);

        Product fresh = productRepository.findById(p.getId()).orElseThrow();
        fresh.setPrice(new BigDecimal("20.00"));
        fresh.setStock(7); // e.g. a stock correction happened
        productRepository.save(fresh);

        saleService.completeSale(cart, BigDecimal.ZERO);

        Product after = productRepository.findById(p.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("20.00").compareTo(after.getPrice()));
        assertEquals(4, after.getStock());
    }

    @Test
    void totalIsComputedServerSideWithDiscount() {
        Product p = product("33.33", 10);
        Sale sale = saleService.completeSale(cart(p, 1), new BigDecimal("10"));

        assertNotNull(sale.getId());
        assertEquals(1, sale.getSaleItems().size());
        assertEquals(new BigDecimal("33.33"), sale.getTotal());
        assertEquals(new BigDecimal("30.00"), sale.getFinalTotal());
        assertEquals(9, stockOf(p));
    }

    @Test
    void discountIsClampedTo0And100() {
        Product p = product("10.00", 10);
        assertEquals(new BigDecimal("0.00"), saleService.completeSale(cart(p, 1), new BigDecimal("150")).getFinalTotal());
        assertEquals(new BigDecimal("10.00"), saleService.completeSale(cart(p, 1), new BigDecimal("-5")).getFinalTotal());
    }

    @Test
    void emptyCartIsRejected() {
        long before = saleRepository.count();
        assertThrows(IllegalStateException.class, () -> saleService.completeSale(new ArrayList<>(), BigDecimal.ZERO));
        assertEquals(before, saleRepository.count());
    }

    @Test
    void nonPositiveQuantityIsRejected() {
        Product p = product("10.00", 10);
        assertThrows(IllegalArgumentException.class, () -> saleService.addItemToSale(p.getBarcode(), 0, new ArrayList<>()));
        assertThrows(IllegalArgumentException.class, () -> saleService.addItemToSale(p.getBarcode(), -5, new ArrayList<>()));

        List<SaleItem> cart = cart(p, 2);
        assertThrows(IllegalArgumentException.class, () -> saleService.updateItemQuantity(p.getBarcode(), -5, cart));
        assertEquals(2, cart.get(0).getQuantity());
    }

    @Test
    void rescanKeepsUnitPriceAndSubtotalConsistent() {
        Product p = product("10.00", 10);
        List<SaleItem> cart = cart(p, 1);

        Product fresh = productRepository.findById(p.getId()).orElseThrow();
        fresh.setPrice(new BigDecimal("12.00"));
        productRepository.save(fresh);

        SaleItem item = saleService.addItemToSale(p.getBarcode(), 1, cart);
        assertEquals(0, item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity())).compareTo(item.getSubtotal()));
    }

    @Test
    void transferToDebtDecreasesStockAndHonorsDueDate() {
        Product p = product("10.00", 10);
        Customer c = new Customer();
        c.setFirstName("Ali");
        c.setLastName("Veli");
        c.setRegistrationDate(LocalDateTime.now());
        c = customerRepository.save(c);

        LocalDate due = LocalDate.now().plusDays(10);
        saleService.transferToDebt(cart(p, 4), c.getId(), due);

        assertEquals(6, stockOf(p));
        List<Debt> debts = debtRepository.findByCustomerOrderByDueDateDesc(c);
        assertEquals(1, debts.size());
        assertEquals(due, debts.get(0).getDueDate().toLocalDate());
    }

    @Test
    void transferToDebtWithStaleCartCannotOversell() {
        Product p = product("10.00", 10);
        Customer c = new Customer();
        c.setFirstName("Ayşe");
        c.setLastName("Kaya");
        c.setRegistrationDate(LocalDateTime.now());
        Long customerId = customerRepository.save(c).getId();
        List<SaleItem> cart = cart(p, 5);

        Product fresh = productRepository.findById(p.getId()).orElseThrow();
        fresh.setStock(1);
        productRepository.save(fresh);

        assertThrows(InsufficientStockException.class,
                () -> saleService.transferToDebt(cart, customerId, LocalDate.now().plusDays(1)));
        assertEquals(1, stockOf(p));
    }
}
