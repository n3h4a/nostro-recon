package com.n3h4a.recon.engine;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.n3h4a.recon.model.Statement;

/** The outcome of one reconciliation run, with the controls a reviewer checks before signing it off. */
public final class ReconResult {

    public final Statement statement;
    public final ReconConfig config;
    public final List<Match> matches;
    public final List<Break> breaks;
    public final int ledgerEntries;
    /** Ledger rows in a different currency from the statement, left out of this account's reconciliation. */
    public final int ledgerOtherCurrency;
    /** Net of all statement entries, credit-positive. */
    public final long statementMovement;
    /** Net of all ledger entries, translated to the statement's point of view. */
    public final long ledgerMovement;

    ReconResult(Statement statement, ReconConfig config, List<Match> matches, List<Break> breaks, int ledgerEntries,
                int ledgerOtherCurrency, long statementMovement, long ledgerMovement) {
        this.statement = statement;
        this.config = config;
        this.matches = Collections.unmodifiableList(matches);
        this.breaks = Collections.unmodifiableList(breaks);
        this.ledgerEntries = ledgerEntries;
        this.ledgerOtherCurrency = ledgerOtherCurrency;
        this.statementMovement = statementMovement;
        this.ledgerMovement = ledgerMovement;
    }

    /** Control 1: the statement adds up on its own (opening + entries = closing). */
    public boolean statementIntegrityOk() {
        return statement.integrityDifference() == 0;
    }

    /** The total difference between the two sides: statement movement minus ledger movement. */
    public long difference() {
        return statementMovement - ledgerMovement;
    }

    /** Sum of the open breaks' effects. */
    public long explained() {
        long sum = 0;
        for (Break b : breaks) {
            sum += b.amount;
        }
        return sum;
    }

    /**
     * Control 2: every unit of the difference is explained by an open break, and nothing is counted twice. If this
     * fails, an entry was lost or used twice, and the run must not be signed off.
     */
    public boolean differenceExplained() {
        return difference() == explained();
    }

    public int statementEntriesMatched() {
        int n = 0;
        for (Match m : matches) {
            n += m.statementIds.size();
        }
        return n;
    }

    public int ledgerEntriesMatched() {
        int n = 0;
        for (Match m : matches) {
            n += m.ledgerIds.size();
        }
        return n;
    }

    /** Share of statement entries matched automatically, 0-100. */
    public double autoMatchRate() {
        int total = statement.entries.size();
        return total == 0 ? 100 : 100.0 * statementEntriesMatched() / total;
    }

    public Map<BreakType, Integer> breaksByType() {
        Map<BreakType, Integer> out = new LinkedHashMap<>();
        for (BreakType t : BreakType.values()) {
            int n = 0;
            for (Break b : breaks) {
                if (b.type == t) {
                    n++;
                }
            }
            if (n > 0) {
                out.put(t, n);
            }
        }
        return out;
    }

    public Map<MatchRule, Integer> matchesByRule() {
        Map<MatchRule, Integer> out = new LinkedHashMap<>();
        for (MatchRule r : MatchRule.values()) {
            int n = 0;
            for (Match m : matches) {
                if (m.rule == r) {
                    n++;
                }
            }
            if (n > 0) {
                out.put(r, n);
            }
        }
        return out;
    }

    public int count(Severity severity) {
        int n = 0;
        for (Break b : breaks) {
            if (b.severity == severity) {
                n++;
            }
        }
        return n;
    }
}
