package com.halilsahin.stockautomation.controller;

import com.halilsahin.stockautomation.entity.Product;
import com.halilsahin.stockautomation.printing.PrinterException;
import com.halilsahin.stockautomation.printing.PrinterService;
import com.halilsahin.stockautomation.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest
class LabelControllerTest {

    @Autowired LabelController labelController;
    @Autowired ProductRepository productRepository;
    @MockBean PrinterService printerService;

    private Product product(String name) {
        Product p = new Product();
        p.setName(name);
        p.setBarcode("20" + String.format("%011d", System.nanoTime() % 100_000_000_000L));
        p.setPrice(new BigDecimal("136.30"));
        return productRepository.save(p);
    }

    @Test
    void shelfAndProductButtonsPrintTheirOwnLabel() {
        Product p = product("RAF URUN");
        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();

        assertEquals("redirect:/labels", labelController.print(p.getId(), "shelf", 2, "raf", 0, flash));
        verify(printerService).printShelfLabel(argThat(x -> x.getId().equals(p.getId())), eq(2));
        assertEquals("raf", flash.get("keyword"));

        flash = new RedirectAttributesModelMap();
        labelController.print(p.getId(), "product", 5, "", 0, flash);
        verify(printerService).printProductLabel(argThat(x -> x.getId().equals(p.getId())), eq(5));
        assertTrue(flash.getFlashAttributes().get("success").toString().contains("8 ürün etiketi"));
    }

    @Test
    void badInputAndPrinterErrorsAreShownNotThrown() {
        Product p = product("HATALI ETIKET");
        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();
        labelController.print(p.getId(), "other", 1, "", 0, flash);
        labelController.print(p.getId(), "shelf", 0, "", 0, flash);
        verifyNoInteractions(printerService);

        doThrow(new PrinterException("XP-490B bulunamadı")).when(printerService).printShelfLabel(any(), anyInt());
        labelController.print(p.getId(), "shelf", 1, "", 0, flash);
        assertTrue(flash.getFlashAttributes().get("error").toString().contains("XP-490B"));
    }

    @Test
    void searchListsMatchingProducts() {
        product("ARANAN KOMIDIN");
        ExtendedModelMap model = new ExtendedModelMap();
        assertEquals("labels", labelController.labels(" komidin ", 0, model));
        @SuppressWarnings("unchecked")
        List<Product> found = (List<Product>) model.get("products");
        assertTrue(found.stream().anyMatch(x -> x.getName().equals("ARANAN KOMIDIN")));
        assertEquals("komidin", model.get("keyword"));
    }
}
