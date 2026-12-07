package com.n3h4a.recon.model;

/** One booked entry on the correspondent's statement, as the correspondent reports it. */
public final class StatementEntry {

    /** Stable id within the run: the account servicer's reference, or a generated one. */
    public final String id;
    /** Always positive, in minor units; the direction is {@link #side}. */
    public final long amount;
    public final String currency;
    /** CREDIT = money into our nostro account, as written on the statement. */
    public final Side side;
    public final Day valueDate;
    public final Day bookingDate;
    /** The payment's own reference (camt EndToEndId, MT940 customer reference); may be empty. */
    public final String reference;
    /** The correspondent's own reference for the entry. */
    public final String bankReference;
    public final String counterparty;
    public final String narrative;
    /** Bank transaction code, e.g. camt family "CHRG"/"INTR" or MT940 "NCHG". */
    public final String typeCode;

    public StatementEntry(String id, long amount, String currency, Side side, Day valueDate, Day bookingDate,
                          String reference, String bankReference, String counterparty, String narrative,
                          String typeCode) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Statement entry " + id + " must have a positive amount");
        }
        this.id = id;
        this.amount = amount;
        this.currency = currency;
        this.side = side;
        this.valueDate = valueDate;
        this.bookingDate = bookingDate == null ? valueDate : bookingDate;
        this.reference = nz(reference);
        this.bankReference = nz(bankReference);
        this.counterparty = nz(counterparty);
        this.narrative = nz(narrative);
        this.typeCode = nz(typeCode);
    }

    /** Signed movement from the statement's point of view: credits positive, debits negative. */
    public long signed() {
        return side == Side.CREDIT ? amount : -amount;
    }

    static String nz(String s) {
        return s == null ? "" : s.trim();
    }
}
