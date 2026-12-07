package com.n3h4a.recon.parse;

import java.util.List;

import com.n3h4a.recon.model.Statement;

/** Reads a statement file whatever its format: camt.053 XML or SWIFT MT940. */
public final class StatementReader {

    private StatementReader() {
    }

    public static List<Statement> read(String text) {
        String t = text == null ? "" : text.trim();
        if (t.startsWith("\uFEFF")) {
            t = t.substring(1);
        }
        if (t.startsWith("<")) {
            return Camt053Parser.parse(t);
        }
        if (t.contains(":20:") || t.contains(":60F:") || t.contains(":61:")) {
            return Mt940Parser.parse(t);
        }
        throw new ParseException("Not a camt.053 or MT940 statement", 1);
    }
}
