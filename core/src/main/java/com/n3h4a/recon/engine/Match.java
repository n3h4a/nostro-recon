package com.n3h4a.recon.engine;

import java.util.Collections;
import java.util.List;

/** Statement and ledger entries that the engine paired, with the evidence for it. */
public final class Match {

    public final String id;
    public final MatchRule rule;
    /** 0-100: how strong the evidence is. Exact references score highest. */
    public final int confidence;
    public final List<String> statementIds;
    public final List<String> ledgerIds;
    /** Statement minus ledger, signed as on the statement; non-zero only for {@link MatchRule#CHARGES_DEDUCTED}. */
    public final long difference;
    public final String explanation;

    Match(String id, MatchRule rule, int confidence, List<String> statementIds, List<String> ledgerIds,
          long difference, String explanation) {
        this.id = id;
        this.rule = rule;
        this.confidence = confidence;
        this.statementIds = Collections.unmodifiableList(statementIds);
        this.ledgerIds = Collections.unmodifiableList(ledgerIds);
        this.difference = difference;
        this.explanation = explanation;
    }
}
