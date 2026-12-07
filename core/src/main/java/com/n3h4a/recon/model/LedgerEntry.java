package com.n3h4a.recon.model;

/** One entry on the nostro account in our own books (the "expected" side of the reconciliation). */
public final class LedgerEntry {

    public final String id;
    public final long amount;
    public final String currency;
    /** Our book entry: DEBIT = we expect money to arrive in the nostro (statement CREDIT). */
    public final Side side;
    public final Day valueDate;
    public final String reference;
    public final String counterparty;
    public final String narrative;

    public LedgerEntry(String id, long amount, String currency, Side side, Day valueDate, String reference,
                       String counterparty, String narrative) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Ledger entry " + id + " must have a positive amount");
        }
        this.id = id;
        this.amount = amount;
        this.currency = currency;
        this.side = side;
        this.valueDate = valueDate;
        this.reference = StatementEntry.nz(reference);
        this.counterparty = StatementEntry.nz(counterparty);
        this.narrative = StatementEntry.nz(narrative);
    }

    /** Signed movement translated to the statement's point of view (ledger DEBIT = statement CREDIT = +). */
    public long signedAsStatement() {
        return side == Side.DEBIT ? amount : -amount;
    }
}
