package com.halilsahin.stockautomation.printing;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EscPosReceiptTest {

    private static final Charset CP857 = Charset.forName("Cp857");

    private static ReceiptData sample(BigDecimal discount, BigDecimal total) {
        return new ReceiptData(
                "Şahin Market",
                LocalDateTime.of(2026, 11, 21, 14, 5),
                42L,
                List.of(
                        new ReceiptData.Line("Süt 1L", new BigDecimal("2"), new BigDecimal("12.50"), new BigDecimal("25.00")),
                        new ReceiptData.Line("Ekmek", new BigDecimal("1"), new BigDecimal("1234.5"), new BigDecimal("1234.50"))),
                new BigDecimal("1259.50"), discount, total, "Nakit");
    }

    private static byte[] build() {
        return EscPosReceipt.build(sample(new BigDecimal("125.95"), new BigDecimal("1133.55")));
    }

    private static String text(byte[] bytes) {
        return new String(bytes, CP857);
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    @Test
    void startsWithInitThenTurkishCodePage() {
        byte[] b = build();
        assertThat(Arrays.copyOf(b, 5)).containsExactly(0x1B, 0x40, 0x1B, 0x74, EscPosReceipt.CODE_PAGE_PC857);
    }

    @Test
    void endsWithFeedAndPartialCut() {
        byte[] b = build();
        assertThat(Arrays.copyOfRange(b, b.length - 4, b.length)).containsExactly(0x1D, 0x56, 0x42, 0x00);
    }

    @Test
    void encodesTurkishCharsInCp857() {
        byte[] b = build();
        // Ş = 0x9E, ü = 0x81, ş = 0x9F in code page 857
        assertThat(indexOf(b, new byte[]{(byte) 0x9E, 'a', 'h', 'i', 'n'})).isPositive();
        assertThat(indexOf(b, new byte[]{'S', (byte) 0x81, 't'})).isPositive();
        assertThat(text(b)).contains("Teşekkür ederiz");
    }

    @Test
    void shopNameIsCenteredBoldDoubleHeight() {
        byte[] b = build();
        byte[] header = {0x1B, 0x61, 0x01, 0x1B, 0x45, 0x01, 0x1D, 0x21, 0x01};
        int at = indexOf(b, header);
        assertThat(at).isPositive();
        assertThat(text(Arrays.copyOfRange(b, at + header.length, at + header.length + 12))).isEqualTo("Şahin Market");
    }

    @Test
    void dateAndSaleNumber() {
        assertThat(text(build())).contains("21.11.2026 14:05").contains("Fiş No: 42");
    }

    @Test
    void itemLinesAreRightAlignedIn48Columns() {
        String t = text(build());
        assertThat(t).contains("\nSüt 1L\n");
        String qtyLine = "  2 x 12,50 TL" + " ".repeat(48 - 14 - 8) + "25,00 TL";
        assertThat(qtyLine).hasSize(48);
        assertThat(t).contains("\n" + qtyLine + "\n");
        String second = "  1 x 1.234,50 TL" + " ".repeat(48 - 17 - 11) + "1.234,50 TL";
        assertThat(t).contains("\n" + second + "\n");
    }

    @Test
    void totalsWithDiscountTotalBold() {
        String t = text(build());
        assertThat(t).contains("\n" + EscPosReceipt.columns("Ara Toplam", "1.259,50 TL") + "\n");
        assertThat(t).contains("\n" + EscPosReceipt.columns("İndirim", "-125,95 TL") + "\n");
        assertThat(t).contains("\u001BE\u0001" + EscPosReceipt.columns("TOPLAM", "1.133,55 TL") + "\n\u001BE\u0000");
        assertThat(t).contains("Nakit");
        assertThat(EscPosReceipt.columns("TOPLAM", "1.133,55 TL")).hasSize(48).startsWith("TOPLAM ").endsWith(" 1.133,55 TL");
    }

    @Test
    void noDiscountLineWhenZero() {
        byte[] b = EscPosReceipt.build(sample(BigDecimal.ZERO, new BigDecimal("1259.50")));
        assertThat(text(b)).doesNotContain("İndirim").contains(EscPosReceipt.columns("TOPLAM", "1.259,50 TL"));
    }

    @Test
    void longNamesWrapAt48() {
        String name = "Çok uzun ürün adı ".repeat(5).trim(); // 89 chars
        ReceiptData d = new ReceiptData("X", LocalDateTime.now(), 1L,
                List.of(new ReceiptData.Line(name, BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN)),
                BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, null);
        String t = text(EscPosReceipt.build(d));
        assertThat(t).contains("\nÇok uzun ürün adı Çok uzun ürün adı Çok uzun\nürün adı Çok uzun ürün adı Çok uzun ürün adı\n");
        assertThat(EscPosReceipt.wrap("x".repeat(100))).containsExactly("x".repeat(48), "x".repeat(48), "xxxx");
    }

    @Test
    void moneyIsTurkishFormatFromBigDecimal() {
        assertThat(EscPosReceipt.money(new BigDecimal("1234.5"))).isEqualTo("1.234,50 TL");
        assertThat(EscPosReceipt.money(new BigDecimal("0.005"))).isEqualTo("0,01 TL");
        assertThat(EscPosReceipt.money(new BigDecimal("1234567.891"))).isEqualTo("1.234.567,89 TL");
        assertThat(EscPosReceipt.money(new BigDecimal("-3"))).isEqualTo("-3,00 TL");
    }

    @Test
    void fractionalQuantityUsesTurkishDecimal() {
        ReceiptData d = new ReceiptData("X", LocalDateTime.now(), 1L,
                List.of(new ReceiptData.Line("Peynir", new BigDecimal("1.250"), new BigDecimal("200"), new BigDecimal("250"))),
                new BigDecimal("250"), BigDecimal.ZERO, new BigDecimal("250"), null);
        assertThat(text(EscPosReceipt.build(d))).contains("  1,25 x 200,00 TL");
    }
}
