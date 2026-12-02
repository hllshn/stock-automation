package com.halilsahin.stockautomation.printing;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Builds ESC/POS bytes for an 80mm thermal receipt printer (Font A, 48 columns). */
public final class EscPosReceipt {

    public static final int WIDTH = 48;

    /**
     * ESC t n code page number for PC857 (Turkish). Xprinter/most Chinese ESC/POS clones use 13;
     * Epson uses 13 too, but some firmwares differ — verify with a test print and change here.
     */
    public static final int CODE_PAGE_PC857 = 13;

    static final Charset CHARSET = Charset.forName("Cp857");

    private static final byte[] INIT = {0x1B, 0x40};
    private static final byte[] CODE_PAGE = {0x1B, 0x74, CODE_PAGE_PC857};
    private static final byte[] ALIGN_LEFT = {0x1B, 0x61, 0x00};
    private static final byte[] ALIGN_CENTER = {0x1B, 0x61, 0x01};
    private static final byte[] BOLD_ON = {0x1B, 0x45, 0x01};
    private static final byte[] BOLD_OFF = {0x1B, 0x45, 0x00};
    private static final byte[] DOUBLE_HEIGHT = {0x1D, 0x21, 0x01};
    private static final byte[] NORMAL_SIZE = {0x1D, 0x21, 0x00};
    private static final byte[] FEED_4 = {0x1B, 0x64, 0x04};
    private static final byte[] PARTIAL_CUT = {0x1D, 0x56, 0x42, 0x00};

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");
    private static final String SEPARATOR = "-".repeat(WIDTH);

    private EscPosReceipt() {
    }

    public static byte[] build(ReceiptData d) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(INIT);
        out.writeBytes(CODE_PAGE);

        out.writeBytes(ALIGN_CENTER);
        out.writeBytes(BOLD_ON);
        out.writeBytes(DOUBLE_HEIGHT);
        text(out, d.shopName() == null ? "" : d.shopName());
        out.writeBytes(NORMAL_SIZE);
        out.writeBytes(BOLD_OFF);
        if (d.date() != null) text(out, DATE.format(d.date()));
        if (d.saleId() != null) text(out, "Fiş No: " + d.saleId());
        out.writeBytes(ALIGN_LEFT);
        text(out, SEPARATOR);

        for (ReceiptData.Line line : d.lines()) {
            for (String part : wrap(line.name())) text(out, part);
            text(out, columns("  " + qty(line.qty()) + " x " + money(line.unitPrice()), money(line.lineTotal())));
        }
        text(out, SEPARATOR);

        text(out, columns("Ara Toplam", money(d.subtotal())));
        if (d.discount() != null && d.discount().signum() != 0) {
            text(out, columns("İndirim", money(d.discount().negate())));
        }
        out.writeBytes(BOLD_ON);
        text(out, columns("TOPLAM", money(d.total())));
        out.writeBytes(BOLD_OFF);
        if (d.paymentNote() != null && !d.paymentNote().isBlank()) {
            for (String part : wrap(d.paymentNote())) text(out, part);
        }
        text(out, SEPARATOR);

        out.writeBytes(ALIGN_CENTER);
        text(out, "Teşekkür ederiz");
        out.writeBytes(ALIGN_LEFT);
        out.writeBytes(FEED_4);
        out.writeBytes(PARTIAL_CUT);
        return out.toByteArray();
    }

    /** "1.234,50 TL" — Turkish grouping/decimal, HALF_UP to 2 places, no double involved. */
    public static String money(BigDecimal amount) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols();
        symbols.setGroupingSeparator('.');
        symbols.setDecimalSeparator(',');
        symbols.setMinusSign('-');
        DecimalFormat format = new DecimalFormat("#,##0.00", symbols);
        format.setRoundingMode(RoundingMode.HALF_UP);
        return format.format(amount == null ? BigDecimal.ZERO : amount) + " TL";
    }

    /** Left text and right text padded to exactly {@link #WIDTH} columns; overflow puts right on its own line. */
    static String columns(String left, String right) {
        int pad = WIDTH - left.length() - right.length();
        if (pad < 1) {
            return left + "\n" + " ".repeat(Math.max(0, WIDTH - right.length())) + right;
        }
        return left + " ".repeat(pad) + right;
    }

    /** Word wrap to {@link #WIDTH}; words longer than a line are hard-split. */
    static List<String> wrap(String s) {
        List<String> lines = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String word : (s == null ? "" : s.trim()).split("\\s+")) {
            while (word.length() > WIDTH) {
                if (!current.isEmpty()) {
                    lines.add(current.toString());
                    current.setLength(0);
                }
                lines.add(word.substring(0, WIDTH));
                word = word.substring(WIDTH);
            }
            if (current.isEmpty()) {
                current.append(word);
            } else if (current.length() + 1 + word.length() <= WIDTH) {
                current.append(' ').append(word);
            } else {
                lines.add(current.toString());
                current.setLength(0);
                current.append(word);
            }
        }
        if (!current.isEmpty()) lines.add(current.toString());
        return lines;
    }

    private static String qty(BigDecimal q) {
        return q.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    private static void text(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(CHARSET));
        out.write('\n');
    }
}
