package com.halilsahin.stockautomation.controller;

import com.halilsahin.stockautomation.entity.Product;
import com.halilsahin.stockautomation.entity.Sale;
import com.halilsahin.stockautomation.entity.SaleItem;
import com.halilsahin.stockautomation.printing.PrinterException;
import com.halilsahin.stockautomation.printing.PrinterService;
import com.halilsahin.stockautomation.printing.ReceiptData;
import com.halilsahin.stockautomation.service.CustomerService;
import com.halilsahin.stockautomation.service.SaleService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SalesControllerReceiptTest {

    private final SaleService saleService = mock(SaleService.class);
    private final PrinterService printerService = mock(PrinterService.class);
    private final SalesController controller =
            new SalesController(saleService, mock(CustomerService.class), printerService);

    private Sale sale() {
        Product p = new Product();
        p.setName("Çay");
        SaleItem item = new SaleItem();
        item.setProduct(p);
        item.setQuantity(2);
        item.setUnitPrice(new BigDecimal("50.00"));
        item.setSubtotal(new BigDecimal("100.00"));
        Sale sale = new Sale();
        sale.setId(7L);
        sale.setDate(LocalDateTime.now());
        sale.setSaleItems(new ArrayList<>(List.of(item)));
        sale.setTotal(new BigDecimal("100.00"));
        sale.setDiscountRate(new BigDecimal("10"));
        sale.setFinalTotal(new BigDecimal("90.00"));
        return sale;
    }

    private MockHttpSession sessionWithCart() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("saleCart", new ArrayList<>(sale().getSaleItems()));
        return session;
    }

    @Test
    void completedSalePrintsReceiptWithServerTotals() {
        when(saleService.completeSale(any(), any())).thenReturn(sale());
        RedirectAttributesModelMap ra = new RedirectAttributesModelMap();

        controller.completeSale(new BigDecimal("10"), sessionWithCart(), ra);

        ArgumentCaptor<ReceiptData> captor = ArgumentCaptor.forClass(ReceiptData.class);
        verify(printerService).printReceipt(captor.capture());
        ReceiptData r = captor.getValue();
        assertEquals(new BigDecimal("90.00"), r.total());
        assertEquals(new BigDecimal("10.00"), r.discount());
        assertEquals(1, r.lines().size());
        assertNotNull(ra.getFlashAttributes().get("success"));
        assertNull(ra.getFlashAttributes().get("warning"));
    }

    @Test
    void printerFailureNeverFailsTheSale() {
        when(saleService.completeSale(any(), any())).thenReturn(sale());
        doThrow(new PrinterException("Yazıcı bulunamadı")).when(printerService).printReceipt(any());
        MockHttpSession session = sessionWithCart();
        RedirectAttributesModelMap ra = new RedirectAttributesModelMap();

        controller.completeSale(BigDecimal.ZERO, session, ra);

        assertNotNull(ra.getFlashAttributes().get("success"));
        assertNull(ra.getFlashAttributes().get("error"));
        assertTrue(ra.getFlashAttributes().get("warning").toString().contains("Yazıcı bulunamadı"));
        assertTrue(((List<?>) session.getAttribute("saleCart")).isEmpty(), "cart cleared: sale is done");
    }
}
