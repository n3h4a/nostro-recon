package com.n3h4a.recon.model;

import java.util.Collections;
import java.util.List;

/** A correspondent's statement of our nostro account for one period. */
public final class Statement {

    public final String statementId;
    public final String account;
    public final String currency;
    /** Signed, credit-positive minor units. */
    public final long openingBalance;
    public final long closingBalance;
    public final Day openingDate;
    public final Day closingDate;
    public final List<StatementEntry> entries;

    public Statement(String statementId, String account, String currency, long openingBalance, Day openingDate,
                     long closingBalance, Day closingDate, List<StatementEntry> entries) {
        this.statementId = statementId;
        this.account = account;
        this.currency = currency;
        this.openingBalance = openingBalance;
        this.openingDate = openingDate;
        this.closingBalance = closingBalance;
        this.closingDate = closingDate;
        this.entries = Collections.unmodifiableList(entries);
    }

    /** Sum of all entries, credit-positive. */
    public long movement() {
        long sum = 0;
        for (StatementEntry e : entries) {
            sum += e.signed();
        }
        return sum;
    }

    /**
     * The first control in any reconciliation: the statement must add up on its own. If opening balance plus
     * the entries does not equal the closing balance, entries are missing or duplicated in the file itself, and
     * matching it against the ledger would give misleading results.
     */
    public long integrityDifference() {
        return openingBalance + movement() - closingBalance;
    }
}
