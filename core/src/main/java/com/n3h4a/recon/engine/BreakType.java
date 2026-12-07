package com.n3h4a.recon.engine;

/**
 * Why an item is still open, who owns it and what they should do. These are the categories a reconciliation
 * team uses to route breaks; the owner names are typical team names in a bank's operations function.
 */
public enum BreakType {
    CHARGES_DIFFERENCE("Amount differs by bank charges", "Finance - fees & charges",
            "Book the difference to the bank-charges account, or claim it back if the payment was sent with charges paid by the sender (OUR)."),
    DUPLICATE_ON_STATEMENT("Same payment twice on the statement", "Payments Investigations",
            "Raise a claim with the correspondent to reverse the duplicate entry."),
    UNEXPECTED_DEBIT("Debit on the statement with nothing in our books", "Payments Investigations",
            "Query the correspondent: an unrecognised debit may be an error or an unauthorised payment."),
    UNIDENTIFIED_RECEIPT("Money received that we have not booked", "Payments Investigations",
            "Identify the payer from the statement details and book the receipt, or return the funds."),
    UNBOOKED_CHARGE("Bank charge on the statement not yet booked", "Finance - fees & charges",
            "Check the charge against the agreed tariff and book it."),
    UNBOOKED_INTEREST("Interest on the statement not yet booked", "Treasury",
            "Check the rate and book the interest."),
    MISSING_ON_STATEMENT("Booked by us, not on the statement", "Payments Investigations",
            "Chase the payment: confirm it was sent, or that the incoming payment is still expected."),
    IN_TRANSIT("Booked by us, value date too recent to be on the statement yet", "Reconciliation team",
            "No action yet: expected on the next statement. Re-check tomorrow."),
    DUPLICATE_IN_LEDGER("Same payment booked twice in our ledger", "Operations - booking team",
            "Reverse the duplicate booking."),
    AMBIGUOUS("Several entries could be the match", "Reconciliation team",
            "Choose the right pair by hand; the candidates are listed.");

    public final String label;
    public final String owner;
    public final String action;

    BreakType(String label, String owner, String action) {
        this.label = label;
        this.owner = owner;
        this.action = action;
    }
}
