package com.halilsahin.stockautomation.printing;

import com.halilsahin.stockautomation.entity.Sale;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Plain input for {@link EscPosReceipt}, decoupled from the JPA entities.
 * Mapping from Sale/SaleItem is done by the caller (sale-flow wiring).
 */
public record ReceiptData(String shopName,
                          LocalDateTime date,
                          Long saleId,
                          List<Line> lines,
                          BigDecimal subtotal,
                          BigDecimal discount,
                          BigDecimal total,
                          String paymentNote) {

    public record Line(String name, BigDecimal qty, BigDecimal unitPrice, BigDecimal lineTotal) {
    }

    public static ReceiptData from(Sale sale, String shopName) {
        List<Line> lines = sale.getSaleItems().stream()
                .map(i -> new Line(i.getProduct().getName(), BigDecimal.valueOf(i.getQuantity()),
                        i.getUnitPrice(), i.getSubtotal()))
                .toList();
        return new ReceiptData(shopName, sale.getDate(), sale.getId(), lines,
                sale.getTotal(), sale.getTotal().subtract(sale.getFinalTotal()), sale.getFinalTotal(), null);
    }
}
