package com.halilsahin.stockautomation.util;

/** EAN-13 check digit (GS1): weights 1,3,1,3... over the first 12 digits. */
public final class Ean13 {

    private Ean13() {
    }

    public static int checkDigit(String first12) {
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (first12.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return (10 - sum % 10) % 10;
    }

    public static boolean isValid(String code) {
        return code != null && code.matches("\\d{13}") && checkDigit(code) == code.charAt(12) - '0';
    }
}
