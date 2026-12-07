package com.n3h4a.recon.model;

/**
 * Amounts are kept as whole minor units (cents, paise) in a {@code long}. Floating point is never used for
 * money: 0.1 + 0.2 is not 0.3 in a double, and a reconciliation that is off by a fraction of a cent does not
 * reconcile.
 */
public final class Money {

    private Money() {
    }

    /** Number of decimal places for an ISO 4217 currency. */
    public static int decimals(String currency) {
        switch (currency == null ? "" : currency.toUpperCase()) {
            case "JPY": case "KRW": case "CLP": case "ISK": case "VND": case "XOF": case "XAF":
                return 0;
            case "BHD": case "KWD": case "OMR": case "JOD": case "TND": case "IQD": case "LYD":
                return 3;
            default:
                return 2;
        }
    }

    /**
     * Parses a decimal amount ("1234.56", "1234,56", "1,234.56" is rejected as ambiguous only when it
     * contains both separators in the wrong order) into minor units for the currency.
     *
     * @param decimalComma true for SWIFT MT formats, which write {@code 1234,56}
     */
    public static long parse(String text, String currency, boolean decimalComma) {
        String s = text.trim();
        if (s.isEmpty()) {
            throw new IllegalArgumentException("Empty amount");
        }
        boolean negative = s.startsWith("-");
        if (negative || s.startsWith("+")) {
            s = s.substring(1);
        }
        char sep = decimalComma ? ',' : '.';
        if (!decimalComma) {
            s = s.replace(",", ""); // thousands separators in CSV exports
        }
        int dot = s.indexOf(sep);
        String whole = dot < 0 ? s : s.substring(0, dot);
        String frac = dot < 0 ? "" : s.substring(dot + 1);
        int dp = decimals(currency);
        if (frac.length() > dp) {
            for (int i = dp; i < frac.length(); i++) {
                if (frac.charAt(i) != '0') {
                    throw new IllegalArgumentException(
                            "Amount " + text + " has more decimals than " + currency + " allows (" + dp + ")");
                }
            }
            frac = frac.substring(0, dp);
        }
        StringBuilder digits = new StringBuilder(whole.isEmpty() ? "0" : whole);
        digits.append(frac);
        for (int i = frac.length(); i < dp; i++) {
            digits.append('0');
        }
        for (int i = 0; i < digits.length(); i++) {
            if (!Character.isDigit(digits.charAt(i))) {
                throw new IllegalArgumentException("Not an amount: " + text);
            }
        }
        long v = Long.parseLong(digits.toString());
        return negative ? -v : v;
    }

    /** Formats minor units as a plain decimal, e.g. 123456 EUR becomes "1234.56". */
    public static String format(long minor, String currency) {
        int dp = decimals(currency);
        boolean negative = minor < 0;
        long abs = Math.abs(minor);
        StringBuilder b = new StringBuilder(Long.toString(abs));
        while (b.length() <= dp) {
            b.insert(0, '0');
        }
        if (dp > 0) {
            b.insert(b.length() - dp, '.');
        }
        return (negative ? "-" : "") + b;
    }

    /** Formats with thousands separators, e.g. "1,234,567.89". */
    public static String display(long minor, String currency) {
        String plain = format(Math.abs(minor), currency);
        int dot = plain.indexOf('.');
        String whole = dot < 0 ? plain : plain.substring(0, dot);
        String frac = dot < 0 ? "" : plain.substring(dot);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < whole.length(); i++) {
            if (i > 0 && (whole.length() - i) % 3 == 0) {
                b.append(',');
            }
            b.append(whole.charAt(i));
        }
        return (minor < 0 ? "-" : "") + b + frac;
    }
}
