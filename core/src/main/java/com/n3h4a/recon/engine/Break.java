package com.n3h4a.recon.engine;

import java.util.Collections;
import java.util.List;

/** An open item: something on one side that the other side does not (fully) explain. */
public final class Break {

    public final String id;
    public final BreakType type;
    public final Severity severity;
    public final List<String> statementIds;
    public final List<String> ledgerIds;
    /** Effect on (statement minus ledger), signed as on the statement. All breaks together add up to the total difference. */
    public final long amount;
    public final String currency;
    public final String valueDate;
    /** Business days from the value date to the statement date (negative = future value date). */
    public final int ageDays;
    public final String agingBucket;
    public final String reason;
    /** For AMBIGUOUS breaks: the entries that could be the match. */
    public final List<String> candidates;
    public final String reference;
    public final String counterparty;

    Break(String id, BreakType type, Severity severity, List<String> statementIds, List<String> ledgerIds,
          long amount, String currency, String valueDate, int ageDays, String reason, List<String> candidates,
          String reference, String counterparty) {
        this.id = id;
        this.type = type;
        this.severity = severity;
        this.statementIds = Collections.unmodifiableList(statementIds);
        this.ledgerIds = Collections.unmodifiableList(ledgerIds);
        this.amount = amount;
        this.currency = currency;
        this.valueDate = valueDate;
        this.ageDays = ageDays;
        this.agingBucket = bucket(ageDays);
        this.reason = reason;
        this.candidates = Collections.unmodifiableList(candidates);
        this.reference = reference;
        this.counterparty = counterparty;
    }

    static String bucket(int age) {
        if (age <= 2) {
            return "0-2 days";
        }
        if (age <= 5) {
            return "3-5 days";
        }
        if (age <= 10) {
            return "6-10 days";
        }
        return "over 10 days";
    }
}
