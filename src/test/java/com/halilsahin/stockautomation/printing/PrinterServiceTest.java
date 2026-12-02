package com.halilsahin.stockautomation.printing;

import com.halilsahin.stockautomation.entity.Product;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrinterServiceTest {

    private static final ReceiptData RECEIPT = new ReceiptData("Dükkan", LocalDateTime.now(), 1L,
            List.of(new ReceiptData.Line("Ürün", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN)),
            BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, null);

    private static PrinterService service(boolean enabled) {
        return new PrinterService(enabled, "no-such-receipt-printer-xyz", "no-such-label-printer-xyz",
                "Dükkan", 2, 2);
    }

    private static Product product() {
        Product p = new Product();
        p.setName("Ürün");
        p.setBarcode("8690000000005");
        p.setPrice(BigDecimal.TEN);
        return p;
    }

    @Test
    void disabledModeOnlyLogs() {
        PrinterService s = service(false);
        assertThatCode(() -> s.printReceipt(RECEIPT)).doesNotThrowAnyException();
        assertThatCode(() -> s.printProductLabel(product(), 2)).doesNotThrowAnyException();
        assertThatCode(() -> s.printShelfLabel(product(), 1)).doesNotThrowAnyException();
        assertThat(s.getShopName()).isEqualTo("Dükkan");
    }

    @Test
    void enabledWithUnknownPrinterThrowsListingAvailable() {
        PrinterService s = service(true);
        assertThatThrownBy(() -> s.printReceipt(RECEIPT))
                .isInstanceOf(PrinterException.class)
                .hasMessageContaining("no-such-receipt-printer-xyz")
                .hasMessageContaining("Mevcut yazıcılar");
        assertThat(s.availablePrinters()).isNotNull();
    }

    @Test
    void enabledWithoutConfiguredNameThrows() {
        PrinterService s = new PrinterService(true, "", "", "Dükkan", 2, 2);
        assertThatThrownBy(() -> s.printShelfLabel(product(), 1))
                .isInstanceOf(PrinterException.class)
                .hasMessageContaining("printer.label.name");
    }
}
