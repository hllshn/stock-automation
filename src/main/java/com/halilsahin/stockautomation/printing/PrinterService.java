package com.halilsahin.stockautomation.printing;

import com.halilsahin.stockautomation.entity.Product;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.print.DocFlavor;
import javax.print.DocPrintJob;
import javax.print.PrintException;
import javax.print.PrintService;
import javax.print.PrintServiceLookup;
import javax.print.SimpleDoc;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/**
 * Sends raw ESC/POS (receipt) and TSPL (label) bytes to OS print queues looked up by name.
 * With printer.enabled=false (default) nothing is printed; the content is only logged.
 */
@Service
public class PrinterService {

    private static final Logger log = LoggerFactory.getLogger(PrinterService.class);

    private final boolean enabled;
    private final String receiptPrinterName;
    private final String labelPrinterName;
    private final String shopName;
    private final int productLabelGapMm;
    private final int shelfLabelGapMm;

    @Autowired
    public PrinterService(@Value("${printer.enabled:false}") boolean enabled,
                          @Value("${printer.receipt.name:}") String receiptPrinterName,
                          @Value("${printer.label.name:}") String labelPrinterName,
                          @Value("${printer.shop-name:}") String shopName,
                          @Value("${printer.label.gap-mm:2}") int productLabelGapMm,
                          @Value("${printer.shelf-label.gap-mm:2}") int shelfLabelGapMm) {
        this.enabled = enabled;
        this.receiptPrinterName = receiptPrinterName;
        this.labelPrinterName = labelPrinterName;
        this.shopName = shopName;
        this.productLabelGapMm = productLabelGapMm;
        this.shelfLabelGapMm = shelfLabelGapMm;
    }

    public String getShopName() {
        return shopName;
    }

    public void printReceipt(ReceiptData data) {
        byte[] bytes = EscPosReceipt.build(data);
        if (!enabled) {
            log.info("printer.enabled=false, fiş yazdırılmadı:\n{}", new String(bytes, EscPosReceipt.CHARSET));
            return;
        }
        send("printer.receipt.name", receiptPrinterName, bytes);
    }

    /** Product roll (4 x 20x40 mm): name + barcode, copies rounded up to rows of 4. */
    public void printProductLabel(Product p, int copies) {
        byte[] bytes = TsplLabel.product(p.getName(), p.getBarcode(), copies, productLabelGapMm);
        sendLabel("ürün", p, copies, bytes);
    }

    /** Shelf roll (one 80x40 mm sticker): name, price, barcode, unit price and today's date. */
    public void printShelfLabel(Product p, int copies) {
        String unit = p.getUnitType() == null ? null : p.getUnitType().getDisplayName();
        byte[] bytes = TsplLabel.shelf(p.getName(), p.getBarcode(), p.getPrice(), unit,
                LocalDate.now(), copies, shelfLabelGapMm);
        sendLabel("raf", p, copies, bytes);
    }

    private void sendLabel(String kind, Product p, int copies, byte[] bytes) {
        if (!enabled) {
            log.info("printer.enabled=false, {} etiketi yazdırılmadı: {} / {} x{} ({} bayt)",
                    kind, p.getName(), p.getBarcode(), copies, bytes.length);
            return;
        }
        send("printer.label.name", labelPrinterName, bytes);
    }

    public List<String> availablePrinters() {
        return Arrays.stream(PrintServiceLookup.lookupPrintServices(null, null))
                .map(PrintService::getName)
                .toList();
    }

    private void send(String property, String printerName, byte[] bytes) {
        if (printerName == null || printerName.isBlank()) {
            throw new PrinterException(property + " ayarlanmamış. Mevcut yazıcılar: " + availablePrinters());
        }
        PrintService service = Arrays.stream(PrintServiceLookup.lookupPrintServices(null, null))
                .filter(s -> s.getName().equalsIgnoreCase(printerName.trim()))
                .findFirst()
                .orElseThrow(() -> new PrinterException(
                        "Yazıcı bulunamadı: '" + printerName + "'. Mevcut yazıcılar: " + availablePrinters()));
        DocPrintJob job = service.createPrintJob();
        try {
            job.print(new SimpleDoc(bytes, DocFlavor.BYTE_ARRAY.AUTOSENSE, null), null);
        } catch (PrintException e) {
            throw new PrinterException("Yazdırma başarısız (" + printerName + "): " + e.getMessage(), e);
        }
    }
}
