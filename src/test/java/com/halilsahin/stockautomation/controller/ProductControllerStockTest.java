package com.halilsahin.stockautomation.controller;

import com.halilsahin.stockautomation.entity.Product;
import com.halilsahin.stockautomation.entity.Transaction;
import com.halilsahin.stockautomation.repository.ProductRepository;
import com.halilsahin.stockautomation.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ProductControllerStockTest {

    @Autowired ProductController productController;
    @Autowired ProductRepository productRepository;
    @Autowired TransactionRepository transactionRepository;

    private Product product(String barcode) {
        Product p = new Product();
        p.setBarcode(barcode);
        p.setName("Stok Test " + barcode);
        p.setStock(5);
        p.setPrice(new BigDecimal("15.00"));
        p.setPurchasePrice(new BigDecimal("10.00"));
        return productRepository.save(p);
    }

    @Test
    void nonPositiveStockAddIsRejected() {
        Product p = product("2000000000001");
        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();
        productController.addStock(p.getId(), -3, flash);
        productController.addStock(p.getId(), 0, flash);

        assertEquals(5, productRepository.findById(p.getId()).orElseThrow().getStock());
        assertTrue(transactionRepository.findByProductOrderByDateDesc(p).isEmpty());
        assertNotNull(flash.getFlashAttributes().get("error"));
    }

    @Test
    void stockInIsValuedAtPurchasePrice() {
        Product p = product("2000000000002");
        productController.addStock(p.getId(), 3, new RedirectAttributesModelMap());

        assertEquals(8, productRepository.findById(p.getId()).orElseThrow().getStock());
        List<Transaction> tx = transactionRepository.findByProductOrderByDateDesc(p);
        assertEquals(1, tx.size());
        assertEquals(0, new BigDecimal("30.00").compareTo(tx.get(0).getAmount()));
    }

    @Test
    void newProductStockInIsValuedAtPurchasePrice() {
        String barcode = "2000000000003";
        productController.addProduct("Yeni", barcode, "", 4, com.halilsahin.stockautomation.enums.UnitType.PIECE,
                15.0, 10.0, 0, new RedirectAttributesModelMap());

        Product p = productRepository.findByBarcode(barcode);
        List<Transaction> tx = transactionRepository.findByProductOrderByDateDesc(p);
        assertEquals(1, tx.size());
        assertEquals(0, new BigDecimal("40.00").compareTo(tx.get(0).getAmount()));
    }
}
