package com.halilsahin.stockautomation.printing;

import com.halilsahin.stockautomation.util.Ean13;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * TSPL bytes for the two label rolls of the Xprinter XP-490B (203 dpi, media centred in the printer).
 * Text is drawn with Java2D into a 1-bit BITMAP (built-in printer fonts have no Turkish letters or ₺);
 * barcodes use the printer's BARCODE command so the bars stay exact. Product labels are rotated 270°
 * (read bottom to top) like the shop's old label software; the shelf label is horizontal.
 */
public final class TsplLabel {

    static final int DOTS_PER_MM = 8;

    /** Product roll: 4 labels of 20 x 40 mm side by side, every column gets the same label. */
    static final int PRODUCT_COLUMNS = 4;
    static final int PRODUCT_WIDTH_MM = 20;
    static final int PRODUCT_LENGTH_MM = 40;

    /** Shelf roll: same 80 x 40 mm page as the product roll, but one single sticker. */
    static final int SHELF_WIDTH_MM = 80;
    static final int SHELF_LENGTH_MM = 40;

    private static final int MARGIN = 16;
    private static final int BARCODE_START = 28; // EAN-13's first digit is printed left of the bars
    private static final String CRLF = "\r\n";
    private static final Locale TR = Locale.forLanguageTag("tr");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private TsplLabel() {
    }

    /** {@code copies} labels rounded up to whole rows of 4: 1 copy prints one row of 4 identical labels. */
    public static byte[] product(String name, String barcode, int copies, int gapMm) {
        checkCopies(copies);
        int rows = (copies + PRODUCT_COLUMNS - 1) / PRODUCT_COLUMNS;
        int width = PRODUCT_WIDTH_MM * DOTS_PER_MM;   // 160 dots across one column
        int length = PRODUCT_LENGTH_MM * DOTS_PER_MM; // 320 dots along the feed
        String code = clean(barcode);

        BufferedImage img = blank(width * PRODUCT_COLUMNS, length);
        StringBuilder barcodes = new StringBuilder();
        for (int c = 0; c < PRODUCT_COLUMNS; c++) {
            Graphics2D g = rotated(img, c * width, length);
            Fitted n = fit(g, upper(name), length - 2 * MARGIN, 26, 14, false);
            g.setFont(n.font());
            g.drawString(n.text(), MARGIN, 8 + g.getFontMetrics().getAscent());
            g.dispose();
            barcodes.append(barcode(code, c * width, length, 44, 72));
        }
        return assemble(PRODUCT_COLUMNS * PRODUCT_WIDTH_MM, PRODUCT_LENGTH_MM, gapMm, img, barcodes, rows);
    }

    public static byte[] shelf(String name, String barcode, BigDecimal price, String unitName,
                               LocalDate date, int copies, int gapMm) {
        checkCopies(copies);
        int width = SHELF_WIDTH_MM * DOTS_PER_MM; // 640 dots, text reads left to right
        String code = clean(barcode);

        BufferedImage img = blank(width, SHELF_LENGTH_MM * DOTS_PER_MM);
        Graphics2D g = graphics(img);
        int usable = width - 2 * MARGIN;

        Fitted n = fit(g, upper(name), usable, 56, 24, true);
        g.setFont(n.font());
        g.drawString(n.text(), MARGIN, 12 + g.getFontMetrics().getAscent());

        Fitted p = fit(g, priceText(price), usable, 80, 32, true);
        g.setFont(p.font());
        FontMetrics pm = g.getFontMetrics();
        g.drawString(p.text(), width - MARGIN - pm.stringWidth(p.text()), 78 + pm.getAscent());

        int infoX = 270; // right of the barcode (EAN-13 at narrow 2 ends around 230)
        int infoWidth = width - MARGIN - infoX;
        drawLine(g, unit(unitName) + " Birim Fiyatı: " + amount(price), infoX, 196, infoWidth, 24);
        drawLine(g, DATE.format(date), infoX, 230, infoWidth, 24);
        drawLine(g, "Fiyatlara KDV Dahildir.", infoX, 266, infoWidth, 22);
        g.dispose();

        String symbology = isEan13(code)
                ? "\"EAN13\",80,1,0,2,2,\"" + code + "\""
                : "\"128\",80,1,0,1,1,\"" + ascii(code) + "\"";
        String bars = "BARCODE " + BARCODE_START + ",192," + symbology + CRLF;
        return assemble(SHELF_WIDTH_MM, SHELF_LENGTH_MM, gapMm, img, bars, copies);
    }

    /** 13 digits with a valid check digit, or 12 digits (printer appends the check digit). */
    static boolean isEan13(String s) {
        return s != null && (s.matches("\\d{12}") || Ean13.isValid(s));
    }

    /**
     * Barcode content must be printable ASCII for TSPL: Turkish letters are transliterated,
     * other non-ASCII becomes '?', and '"' is escaped as TSPL's \["].
     */
    static String ascii(String s) {
        String t = s.replace('ş', 's').replace('Ş', 'S')
                .replace('ğ', 'g').replace('Ğ', 'G')
                .replace('ı', 'i').replace('İ', 'I')
                .replace('ö', 'o').replace('Ö', 'O')
                .replace('ü', 'u').replace('Ü', 'U')
                .replace('ç', 'c').replace('Ç', 'C')
                .toUpperCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(t.length());
        for (char c : t.toCharArray()) {
            if (c == '"') out.append("\\[\"]");
            else if (c < 0x20 || c > 0x7E) out.append('?');
            else out.append(c);
        }
        return out.toString();
    }

    /**
     * BARCODE rotated 270° at (u = {@link #BARCODE_START}, v = {@code top}) of the rotated frame.
     * TSPL rotates around the reference point, so the bars grow towards +x and towards smaller y.
     */
    private static String barcode(String code, int xOffset, int length, int top, int height) {
        String symbology = isEan13(code)
                ? "\"EAN13\"," + height + ",1,270,2,2,\"" + code + "\""
                : "\"128\"," + height + ",1,270,1,1,\"" + ascii(code) + "\"";
        return "BARCODE " + (xOffset + top) + "," + (length - BARCODE_START) + "," + symbology + CRLF;
    }

    private static byte[] assemble(int widthMm, int lengthMm, int gapMm, BufferedImage img,
                                   CharSequence barcodes, int count) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ascii(out, "SIZE " + widthMm + " mm," + lengthMm + " mm" + CRLF
                + "GAP " + gapMm + " mm,0 mm" + CRLF
                + "DIRECTION 1" + CRLF
                + "CLS" + CRLF
                + "BITMAP 0,0," + img.getWidth() / 8 + "," + img.getHeight() + ",0,");
        // TYPE_BYTE_BINARY stores white as 1 and black as 0, which is exactly TSPL's bitmap format
        out.writeBytes(((DataBufferByte) img.getRaster().getDataBuffer()).getData());
        // BARCODE after BITMAP: the bitmap's overwrite mode would otherwise blank the bars
        ascii(out, CRLF + barcodes + "PRINT 1," + count + CRLF);
        return out.toByteArray();
    }

    private static BufferedImage blank(int width, int height) {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.dispose();
        return img;
    }

    /** Graphics where (u, v) = (along the text, down from the text's top) maps to printer (x + v, length - u). */
    private static Graphics2D rotated(BufferedImage img, int xOffset, int length) {
        Graphics2D g = graphics(img);
        g.translate(xOffset, length);
        g.rotate(-Math.PI / 2);
        return g;
    }

    private static Graphics2D graphics(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setColor(Color.BLACK);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        return g;
    }

    private record Fitted(Font font, String text) {
    }

    /** Largest font from {@code max} down to {@code min} that fits; below that the text is cut. */
    private static Fitted fit(Graphics2D g, String text, int maxWidth, int max, int min, boolean bold) {
        Font font = null;
        for (int size = max; size >= min; size--) {
            font = new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, size);
            if (g.getFontMetrics(font).stringWidth(text) <= maxWidth) return new Fitted(font, text);
        }
        FontMetrics fm = g.getFontMetrics(font);
        String cut = text;
        while (!cut.isEmpty() && fm.stringWidth(cut) > maxWidth) cut = cut.substring(0, cut.length() - 1);
        return new Fitted(font, cut);
    }

    private static void drawLine(Graphics2D g, String text, int u, int v, int maxWidth, int size) {
        Fitted f = fit(g, text, maxWidth, size, 12, false);
        g.setFont(f.font());
        g.drawString(f.text(), u, v + g.getFontMetrics().getAscent());
    }

    /** "₺136,30", or "136,30 TL" when the installed font has no ₺ glyph. */
    private static String priceText(BigDecimal price) {
        boolean lira = new Font(Font.SANS_SERIF, Font.BOLD, 72).canDisplay('₺');
        return lira ? "₺" + amount(price) : EscPosReceipt.money(price);
    }

    private static String amount(BigDecimal price) {
        String money = EscPosReceipt.money(price);
        return money.substring(0, money.length() - " TL".length());
    }

    private static String unit(String unitName) {
        String u = unitName == null || unitName.isBlank() ? "ADET" : unitName.trim();
        String lower = u.toLowerCase(TR);
        return lower.substring(0, 1).toUpperCase(TR) + lower.substring(1);
    }

    private static String upper(String s) {
        return s == null ? "" : s.trim().toUpperCase(TR);
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    private static void checkCopies(int copies) {
        if (copies < 1) throw new IllegalArgumentException("Kopya sayısı en az 1 olmalı: " + copies);
    }

    private static void ascii(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.US_ASCII));
    }
}
