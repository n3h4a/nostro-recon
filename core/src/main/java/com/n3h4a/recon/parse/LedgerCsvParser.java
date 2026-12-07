package com.n3h4a.recon.parse;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.n3h4a.recon.model.Day;
import com.n3h4a.recon.model.LedgerEntry;
import com.n3h4a.recon.model.Money;
import com.n3h4a.recon.model.Side;

/**
 * Reads the nostro account's entries from our own ledger, exported as CSV with a header row:
 * {@code id,value_date,currency,amount,side,reference,counterparty,narrative}.
 * Column order does not matter, a few common header spellings are accepted, and quoted fields follow RFC 4180.
 * {@code side} is our book entry: DR (we expect money in) or CR (we expect money out).
 */
public final class LedgerCsvParser {

    private LedgerCsvParser() {
    }

    private static final String[][] ALIASES = {
        {"id", "entry_id", "entryid", "ledger_id", "txn_id"},
        {"value_date", "valuedate", "value date", "date"},
        {"currency", "ccy"},
        {"amount", "amt"},
        {"side", "dr_cr", "drcr", "direction", "debit_credit"},
        {"reference", "ref", "end_to_end_id", "endtoendid"},
        {"counterparty", "party", "counterparty_name"},
        {"narrative", "description", "details", "memo"},
    };

    public static List<LedgerEntry> parse(String csv) {
        List<List<String>> rows = rows(csv == null ? "" : csv);
        if (rows.isEmpty()) {
            throw new ParseException("The ledger file is empty", 0);
        }
        Map<String, Integer> col = header(rows.get(0));
        for (String required : new String[] {"id", "value_date", "currency", "amount", "side"}) {
            if (!col.containsKey(required)) {
                throw new ParseException("The ledger file needs a '" + required + "' column", 1);
            }
        }
        List<LedgerEntry> out = new ArrayList<>();
        for (int r = 1; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            if (row.size() == 1 && row.get(0).trim().isEmpty()) {
                continue;
            }
            int line = r + 1;
            try {
                String ccy = get(row, col, "currency").toUpperCase();
                long amount = Money.parse(get(row, col, "amount"), ccy, false);
                Side side = side(get(row, col, "side"));
                if (amount < 0) {
                    amount = -amount;
                    side = side.mirror();
                }
                out.add(new LedgerEntry(get(row, col, "id"), amount, ccy, side, Day.parse(get(row, col, "value_date")),
                        get(row, col, "reference"), get(row, col, "counterparty"), get(row, col, "narrative")));
            } catch (ParseException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new ParseException("Cannot read ledger row: " + e.getMessage(), line);
            }
        }
        return out;
    }

    private static Side side(String v) {
        switch (v.trim().toUpperCase()) {
            case "DR": case "D": case "DEBIT": case "DBIT":
                return Side.DEBIT;
            case "CR": case "C": case "CREDIT": case "CRDT":
                return Side.CREDIT;
            default:
                throw new IllegalArgumentException("side must be DR or CR, not '" + v + "'");
        }
    }

    private static Map<String, Integer> header(List<String> row) {
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < row.size(); i++) {
            String h = row.get(i).trim().toLowerCase();
            for (String[] names : ALIASES) {
                for (String n : names) {
                    if (h.equals(n)) {
                        col.putIfAbsent(names[0], i);
                    }
                }
            }
        }
        return col;
    }

    private static String get(List<String> row, Map<String, Integer> col, String name) {
        Integer i = col.get(name);
        return i == null || i >= row.size() ? "" : row.get(i).trim();
    }

    /** RFC 4180: quoted fields may contain commas, line breaks and doubled quotes. */
    static List<List<String>> rows(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        int i = text.startsWith("\uFEFF") ? 1 : 0;
        for (; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(field.toString());
                field.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }
}
