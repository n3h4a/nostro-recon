package com.n3h4a.recon.parse;

/** A statement or ledger file that cannot be read, with the line where the problem is. */
public final class ParseException extends RuntimeException {

    public final int line;

    public ParseException(String message, int line) {
        super(line > 0 ? message + " (line " + line + ")" : message);
        this.line = line;
    }
}
