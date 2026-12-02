package com.halilsahin.stockautomation.controller;

import com.halilsahin.stockautomation.entity.Product;
import com.halilsahin.stockautomation.enums.UnitType;
import com.halilsahin.stockautomation.printing.PrinterException;
import com.halilsahin.stockautomation.printing.PrinterService;
import com.halilsahin.stockautomation.repository.ProductRepository;
import com.halilsahin.stockautomation.util.Ean13;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest
class ProductAutoBarcodeTest {

    @Autowired ProductController productController;
    @Autowired ProductRepository productRepository;
    @MockBean PrinterService printerService;

    private Product add(String name, String barcode, int stock, int labelCopies, RedirectAttributesModelMap flash) {
        productController.addProduct(name, barcode, "", stock, UnitType.PIECE, 25.0, 10.0, labelCopies, flash);
        return productRepository.findAll().stream().filter(p -> p.getName().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void checkDigitMatchesKnownEan13() {
        assertEquals(1, Ean13.checkDigit("400638133393")); // 4006381333931
        assertTrue(Ean13.isValid("4006381333931"));
        assertFalse(Ean13.isValid("4006381333932"));
        assertFalse(Ean13.isValid("123"));
    }

    @Test
    void blankBarcodeGetsSequentialInStoreEan13() {
        Product first = add("OTO BARKOD 1", "", 3, 0, new RedirectAttributesModelMap());
        Product second = add("OTO BARKOD 2", "  ", 3, 0, new RedirectAttributesModelMap());

        assertTrue(first.getBarcode().startsWith("20"), first.getBarcode());
        assertTrue(Ean13.isValid(first.getBarcode()), "valid check digit: " + first.getBarcode());
        assertTrue(Ean13.isValid(second.getBarcode()));
        long a = Long.parseLong(first.getBarcode().substring(2, 12));
        long b = Long.parseLong(second.getBarcode().substring(2, 12));
        assertEquals(a + 1, b, "sequence continues");
    }

    @Test
    void sequenceSkipsPastManuallyEnteredInStoreCodes() {
        // Someone typed a high in-store code by hand; generator must not collide with it.
        String manual = "20" + "0000500000" + Ean13.checkDigit("200000500000");
        add("ELLE GIRILEN", manual, 1, 0, new RedirectAttributesModelMap());

        Product next = add("SONRAKI OTO", "", 1, 0, new RedirectAttributesModelMap());

        assertTrue(next.getBarcode().compareTo(manual) > 0, next.getBarcode());
        assertTrue(Ean13.isValid(next.getBarcode()));
    }

    @Test
    void labelsArePrintedWithGeneratedBarcode() {
        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();
        Product p = add("ETIKETLI URUN", "", 12, 12, flash);

        verify(printerService).printProductLabel(argThat(x -> x.getBarcode().equals(p.getBarcode())), eq(12));
        assertTrue(flash.getFlashAttributes().get("success").toString().contains(p.getBarcode()));
    }

    @Test
    void zeroCopiesPrintsNothing() {
        add("ETIKETSIZ", "", 5, 0, new RedirectAttributesModelMap());
        verify(printerService, never()).printProductLabel(argThat(x -> x.getName().equals("ETIKETSIZ")), anyInt());
    }

    @Test
    void printerFailureStillSavesProduct() {
        doThrow(new PrinterException("XP-490B bulunamadı"))
                .when(printerService).printProductLabel(argThat(x -> x.getName().equals("YAZICI HATASI")), anyInt());
        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();

        Product p = add("YAZICI HATASI", "", 2, 2, flash);

        assertNotNull(p.getId());
        assertTrue(flash.getFlashAttributes().get("warning").toString().contains("XP-490B"));
    }

    @Test
    void typedBarcodeStillNeeds13Digits() {
        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();
        productController.addProduct("KISA", "12345", "", 1, UnitType.PIECE, 1.0, 1.0, 0, flash);
        assertNotNull(flash.getFlashAttributes().get("error"));
        assertTrue(productRepository.findAll().stream().noneMatch(p -> p.getName().equals("KISA")));
    }
}
