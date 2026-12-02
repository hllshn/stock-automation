package com.halilsahin.stockautomation.printing;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TsplLabelTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 2);

    /** Bytes as text; the bitmap part is binary but ISO-8859-1 keeps one char per byte. */
    private static String text(byte[] b) {
        return new String(b, StandardCharsets.ISO_8859_1);
    }

    /** The raw BITMAP payload (widthBytes * height bytes after the command's last comma). */
    private static byte[] bitmap(byte[] tspl, int widthBytes, int height) {
        String head = "BITMAP 0,0," + widthBytes + "," + height + ",0,";
        int start = text(tspl).indexOf(head) + head.length();
        assertThat(start).isGreaterThan(head.length());
        assertThat(text(tspl).substring(start + widthBytes * height)).startsWith("\r\nBARCODE ");
        return Arrays.copyOfRange(tspl, start, start + widthBytes * height);
    }

    private static boolean black(byte[] bmp, int widthBytes, int x, int y) {
        return (bmp[y * widthBytes + x / 8] & (0x80 >> (x % 8))) == 0; // 0 bit = printed dot
    }

    @Test
    void productRowIsFourIdenticalRotatedLabelsOn80x40() {
        byte[] tspl = TsplLabel.product("Komidin Evita Desenli", "8690000000005", 1, 2);
        String t = text(tspl);

        assertThat(t).startsWith("SIZE 80 mm,40 mm\r\nGAP 2 mm,0 mm\r\nDIRECTION 1\r\nCLS\r\nBITMAP 0,0,80,320,0,");
        assertThat(t).endsWith(String.join("\r\n",
                "BARCODE 44,292,\"EAN13\",72,1,270,2,2,\"8690000000005\"",
                "BARCODE 204,292,\"EAN13\",72,1,270,2,2,\"8690000000005\"",
                "BARCODE 364,292,\"EAN13\",72,1,270,2,2,\"8690000000005\"",
                "BARCODE 524,292,\"EAN13\",72,1,270,2,2,\"8690000000005\"",
                "PRINT 1,1", ""));

        byte[] bmp = bitmap(tspl, 80, 320);
        int dots = 0;
        for (int y = 0; y < 320; y++) {
            for (int x = 0; x < 160; x++) {
                boolean b = black(bmp, 80, x, y);
                if (b) dots++;
                // the name sits left of the bars (x < 44) and every column is the same label
                if (b) assertThat(x).isLessThan(44);
                for (int c = 1; c < 4; c++) assertThat(black(bmp, 80, c * 160 + x, y)).isEqualTo(b);
            }
        }
        assertThat(dots).isGreaterThan(200);
    }

    @Test
    void productCopiesRoundUpToRowsOfFour() {
        assertThat(text(TsplLabel.product("A", "8690000000005", 4, 2))).endsWith("PRINT 1,1\r\n");
        assertThat(text(TsplLabel.product("A", "8690000000005", 5, 2))).endsWith("PRINT 1,2\r\n");
        assertThat(text(TsplLabel.product("A", "8690000000005", 12, 3)))
                .contains("GAP 3 mm,0 mm").endsWith("PRINT 1,3\r\n");
        assertThatThrownBy(() -> TsplLabel.product("A", "1", 0, 2)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shelfLabelIsOneHorizontal80x40Sticker() {
        byte[] tspl = TsplLabel.shelf("Komidin Evita Desenli Lüx", "8690000000005",
                new BigDecimal("136.3"), "ADET", DAY, 3, 2);
        String t = text(tspl);

        assertThat(t).startsWith("SIZE 80 mm,40 mm\r\nGAP 2 mm,0 mm\r\nDIRECTION 1\r\nCLS\r\nBITMAP 0,0,80,320,0,");
        assertThat(t).endsWith("\r\nBARCODE 28,192,\"EAN13\",80,1,0,2,2,\"8690000000005\"\r\nPRINT 1,3\r\n");

        byte[] bmp = bitmap(tspl, 80, 320);
        int nameDots = 0, priceDots = 0, rightHalf = 0;
        for (int y = 0; y < 320; y++) {
            for (int x = 0; x < 640; x++) {
                if (!black(bmp, 80, x, y)) continue;
                if (y < 76) nameDots++;
                else if (y < 180) priceDots++;
                if (x > 400) rightHalf++;
                // nothing drawn where the printer puts the bars and digits (x 28..240, y 192..300)
                assertThat(x >= 20 && x < 250 && y >= 186).isFalse();
            }
        }
        assertThat(nameDots).isGreaterThan(1000); // horizontal name across the sticker
        assertThat(priceDots).isGreaterThan(1000);
        assertThat(rightHalf).isGreaterThan(500); // spreads over the whole 80 mm width
    }

    @Test
    void nonEanBarcodeFallsBackToCode128() {
        assertThat(text(TsplLabel.product("A", "ABC-123", 1, 2)))
                .contains("BARCODE 44,292,\"128\",72,1,270,1,1,\"ABC-123\"");
        assertThat(text(TsplLabel.shelf("A", "8690000000004", BigDecimal.ONE, null, DAY, 1, 2)))
                .contains("BARCODE 28,192,\"128\",80,1,0,1,1,\"8690000000004\"");
        // 12 digits: printer appends the EAN check digit
        assertThat(text(TsplLabel.product("A", "869000000000", 1, 2))).contains("\"EAN13\",72,1,270,2,2,\"869000000000\"");
    }

    @Test
    void validEan13Check() {
        assertThat(TsplLabel.isEan13("4006381333931")).isTrue();
        assertThat(TsplLabel.isEan13("4006381333932")).isFalse();
        assertThat(TsplLabel.isEan13("400638133393")).isTrue();
        assertThat(TsplLabel.isEan13("40063813339a1")).isFalse();
    }

    @Test
    void barcodeTextIsPrintableAscii() {
        assertThat(TsplLabel.ascii("şğıİöüçŞĞÖÜÇ é\"x")).isEqualTo("SGIIOUCSGOUC ?\\[\"]X");
    }

    @Test
    void veryLongNameIsCutInsteadOfOverflowing() {
        byte[] tspl = TsplLabel.product("A".repeat(200), "8690000000005", 1, 2);
        byte[] bmp = bitmap(tspl, 80, 320);
        // 16-dot margin at both ends of the label length stays empty
        for (int x = 0; x < 160; x++) {
            for (int y = 0; y < 8; y++) assertThat(black(bmp, 80, x, y)).isFalse();
            for (int y = 312; y < 320; y++) assertThat(black(bmp, 80, x, y)).isFalse();
        }
    }
}
