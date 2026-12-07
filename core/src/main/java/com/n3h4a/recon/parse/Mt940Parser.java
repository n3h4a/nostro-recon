package com.n3h4a.recon.parse;

import java.util.ArrayList;
import java.util.List;

import com.n3h4a.recon.model.Day;
import com.n3h4a.recon.model.Money;
import com.n3h4a.recon.model.Side;
import com.n3h4a.recon.model.Statement;
import com.n3h4a.recon.model.StatementEntry;

/**
 * Reads SWIFT MT940 customer statements: the classic text format that many correspondents still send next to,
 * or instead of, camt.053. A file may hold several statements.
 *
 * <pre>
 * :20:  transaction reference      :25: account            :28C: statement number
 * :60F: opening balance            :61: statement line     :86:  information for the line above
 * :62F: closing balance
 * </pre>
 */
public final class Mt940Parser {

    private Mt940Parser() {
    }

    private static final class Field {
        final String tag;
        final StringBuilder value = new StringBuilder();
        final int line;

        Field(String tag, int line) {
            this.tag = tag;
            this.line = line;
        }
    }

    public static List<Statement> parse(String text) {
        List<Field> fields = fields(text);
        List<Statement> statements = new ArrayList<>();
        String ref = "";
        String account = "";
        String number = "";
        String currency = "";
        long opening = 0;
        Day openingDate = null;
        boolean haveOpening = false;
        List<StatementEntry> entries = new ArrayList<>();
        StatementEntry pending = null;
        String[] pendingParts = null;

        for (Field f : fields) {
            String v = f.value.toString();
            switch (f.tag) {
                case "20" -> ref = v.trim();
                case "25" -> account = v.trim();
                case "28C", "28" -> number = v.trim();
                case "60F", "60M" -> {
                    Balance b = balance(v, f.line);
                    opening = b.amount;
                    openingDate = b.date;
                    currency = b.currency;
                    haveOpening = true;
                }
                case "61" -> {
                    if (pending != null) {
                        entries.add(pending);
                    }
                    pendingParts = new String[] {v};
                    pending = statementLine(v, currency, f.line, ref, entries.size() + 1, "");
                }
                case "86" -> {
                    if (pending != null) {
                        pending = statementLine(pendingParts[0], currency, f.line, ref, entries.size() + 1, v);
                    }
                }
                case "62F", "62M" -> {
                    if (pending != null) {
                        entries.add(pending);
                        pending = null;
                    }
                    if (!haveOpening) {
                        throw new ParseException("Closing balance without an opening balance (:60F:)", f.line);
                    }
                    Balance b = balance(v, f.line);
                    String id = (ref.isEmpty() ? "MT940" : ref) + (number.isEmpty() ? "" : "/" + number);
                    statements.add(new Statement(id, account, currency, opening, openingDate, b.amount, b.date,
                            entries));
                    entries = new ArrayList<>();
                    haveOpening = false;
                }
                default -> {
                    // :21:, :64:, :65: and others carry nothing the reconciliation needs
                }
            }
        }
        if (statements.isEmpty()) {
            throw new ParseException("No complete MT940 statement found (need :60F: and :62F:)", 0);
        }
        return statements;
    }

    /** Splits the text into :tag: fields; lines that do not start a new tag continue the previous field. */
    private static List<Field> fields(String text) {
        List<Field> out = new ArrayList<>();
        Field current = null;
        String[] lines = (text == null ? "" : text).replace("\r\n", "\n").replace('\r', '\n').split("\n");
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            if (l.startsWith("{") || l.equals("-}") || l.equals("-")) {
                continue; // SWIFT block headers and trailers
            }
            if (l.length() > 3 && l.charAt(0) == ':') {
                int end = l.indexOf(':', 1);
                if (end > 1 && end <= 4) {
                    current = new Field(l.substring(1, end), i + 1);
                    current.value.append(l.substring(end + 1));
                    out.add(current);
                    continue;
                }
            }
            if (current != null && !l.isEmpty()) {
                current.value.append('\n').append(l);
            }
        }
        return out;
    }

    private static final class Balance {
        long amount;
        Day date;
        String currency;
    }

    /** {@code C251205EUR1234,56}: credit/debit mark, YYMMDD, currency, amount with a decimal comma. */
    private static Balance balance(String v, int line) {
        String s = v.trim();
        try {
            Balance b = new Balance();
            char mark = s.charAt(0);
            b.date = Day.parseYymmdd(s.substring(1, 7));
            b.currency = s.substring(7, 10);
            b.amount = Money.parse(s.substring(10), b.currency, true);
            if (mark == 'D') {
                b.amount = -b.amount;
            }
            return b;
        } catch (RuntimeException e) {
            throw new ParseException("Cannot read balance '" + s + "'", line);
        }
    }

    /**
     * {@code :61:2512051205C12500,00NTRFE2E-2025-00142//CB25120588231}
     * value date (YYMMDD), optional entry date (MMDD), mark (C, D, RC, RD), optional funds code, amount,
     * transaction type (N + 3 characters), customer reference, optional {@code //} bank reference.
     */
    private static StatementEntry statementLine(String raw, String currency, int line, String stmtRef, int seq,
                                                String info) {
        String v = raw.split("\n", 2)[0].trim();
        String supplementary = raw.contains("\n") ? raw.substring(raw.indexOf('\n') + 1).trim() : "";
        try {
            int p = 0;
            Day value = Day.parseYymmdd(v.substring(p, p + 6));
            p += 6;
            Day entryDate = null;
            if (Character.isDigit(v.charAt(p))) {
                int mm = Integer.parseInt(v.substring(p, p + 2));
                int dd = Integer.parseInt(v.substring(p + 2, p + 4));
                int year = value.year();
                // The entry date has no year: a December entry for a January value date belongs to the year before.
                if (mm == 12 && value.month() == 1) {
                    year--;
                } else if (mm == 1 && value.month() == 12) {
                    year++;
                }
                entryDate = Day.of(year, mm, dd);
                p += 4;
            }
            Side side;
            String code = "";
            if (v.startsWith("RC", p)) {
                side = Side.DEBIT; // reversal of a credit takes money out
                code = "REVERSAL";
                p += 2;
            } else if (v.startsWith("RD", p)) {
                side = Side.CREDIT; // reversal of a debit puts money back
                code = "REVERSAL";
                p += 2;
            } else if (v.charAt(p) == 'C') {
                side = Side.CREDIT;
                p++;
            } else if (v.charAt(p) == 'D') {
                side = Side.DEBIT;
                p++;
            } else {
                throw new IllegalArgumentException("mark");
            }
            if (Character.isLetter(v.charAt(p))) {
                p++; // funds code (third letter of the currency code)
            }
            int amountStart = p;
            while (p < v.length() && (Character.isDigit(v.charAt(p)) || v.charAt(p) == ',')) {
                p++;
            }
            long amount = Money.parse(v.substring(amountStart, p), currency, true);
            String type = v.substring(p, Math.min(p + 4, v.length()));
            p += 4;
            String rest = p < v.length() ? v.substring(p) : "";
            String customerRef = rest;
            String bankRef = "";
            int slash = rest.indexOf("//");
            if (slash >= 0) {
                customerRef = rest.substring(0, slash);
                bankRef = rest.substring(slash + 2);
            }
            if (customerRef.equalsIgnoreCase("NONREF")) {
                customerRef = "";
            }
            String narrative = (info + " " + supplementary).trim().replace('\n', ' ');
            String typeCode = type.length() == 4 ? type.substring(1) : type;
            if (!code.isEmpty()) {
                typeCode = typeCode + " " + code;
            }
            String id = bankRef.isEmpty() ? stmtRef + "-" + seq : bankRef;
            return new StatementEntry(id, amount, currency, side, value, entryDate, customerRef, bankRef,
                    counterparty(info), narrative, typeCode);
        } catch (RuntimeException e) {
            throw new ParseException("Cannot read statement line ':61:" + v + "'", line);
        }
    }

    /** Best effort: a {@code /NAME/} or {@code ?32} sub-field when the bank uses a structured :86:. */
    private static String counterparty(String info) {
        if (info == null) {
            return "";
        }
        String flat = info.replace("\n", "");
        int at = flat.indexOf("/NAME/");
        if (at >= 0) {
            String rest = flat.substring(at + 6);
            int end = rest.indexOf('/');
            return (end < 0 ? rest : rest.substring(0, end)).trim();
        }
        at = flat.indexOf("?32");
        if (at >= 0) {
            String rest = flat.substring(at + 3);
            int end = rest.indexOf('?');
            return (end < 0 ? rest : rest.substring(0, end)).trim();
        }
        return "";
    }
}
