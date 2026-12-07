package com.n3h4a.recon.report;

import java.util.List;
import java.util.Map;

import com.n3h4a.recon.engine.Break;
import com.n3h4a.recon.engine.BreakType;
import com.n3h4a.recon.engine.Match;
import com.n3h4a.recon.engine.MatchRule;
import com.n3h4a.recon.engine.ReconResult;
import com.n3h4a.recon.engine.Severity;
import com.n3h4a.recon.model.Money;
import com.n3h4a.recon.model.Statement;

/**
 * The JSON form of a reconciliation. Lives in the core so the command line and the browser dashboard produce
 * exactly the same document. Amounts are given both as minor units (for machines) and as decimals (for people).
 */
public final class ReconJson {

    private ReconJson() {
    }

    public static String render(ReconResult r, String version) {
        Statement st = r.statement;
        String ccy = st.currency;
        StringBuilder b = new StringBuilder();
        b.append("{\n");
        b.append("  \"tool\": \"nostro-recon\",\n  \"version\": ").append(str(version)).append(",\n");
        b.append("  \"statement\": {\"id\": ").append(str(st.statementId)).append(", \"account\": ").append(str(st.account))
                .append(", \"currency\": ").append(str(ccy)).append(", \"date\": ").append(str(st.closingDate.toString()))
                .append(", \"opening\": ").append(amt(st.openingBalance, ccy)).append(", \"closing\": ")
                .append(amt(st.closingBalance, ccy)).append(", \"entries\": ").append(st.entries.size()).append("},\n");
        b.append("  \"ledger\": {\"entries\": ").append(r.ledgerEntries).append(", \"otherCurrency\": ")
                .append(r.ledgerOtherCurrency).append("},\n");
        b.append("  \"controls\": {\"statementAddsUp\": ").append(r.statementIntegrityOk())
                .append(", \"statementIntegrityDifference\": ").append(amt(st.integrityDifference(), ccy))
                .append(", \"statementMovement\": ").append(amt(r.statementMovement, ccy))
                .append(", \"ledgerMovement\": ").append(amt(r.ledgerMovement, ccy))
                .append(", \"difference\": ").append(amt(r.difference(), ccy))
                .append(", \"explainedByBreaks\": ").append(amt(r.explained(), ccy))
                .append(", \"differenceExplained\": ").append(r.differenceExplained()).append("},\n");
        b.append("  \"summary\": {\"statementMatched\": ").append(r.statementEntriesMatched())
                .append(", \"ledgerMatched\": ").append(r.ledgerEntriesMatched())
                .append(", \"autoMatchRate\": ").append(Math.round(r.autoMatchRate() * 10) / 10.0)
                .append(", \"openBreaks\": ").append(r.breaks.size())
                .append(", \"high\": ").append(r.count(Severity.HIGH))
                .append(", \"medium\": ").append(r.count(Severity.MEDIUM))
                .append(", \"low\": ").append(r.count(Severity.LOW))
                .append(", \"agedOverLimit\": ").append(aged(r))
                .append(", \"highValueAtRisk\": ").append(amt(highValue(r), ccy))
                .append(", \"matchesByRule\": ").append(rules(r.matchesByRule()))
                .append(", \"breaksByType\": ").append(types(r.breaksByType())).append("},\n");
        b.append("  \"config\": {\"dateWindowDays\": ").append(r.config.dateWindowDays)
                .append(", \"chargeTolerance\": ").append(amt(r.config.chargeTolerance, ccy))
                .append(", \"fuzzyThreshold\": ").append(r.config.fuzzyThreshold)
                .append(", \"timingDays\": ").append(r.config.timingDays)
                .append(", \"agedDays\": ").append(r.config.agedDays).append("},\n");
        b.append("  \"breaks\": [");
        for (int k = 0; k < r.breaks.size(); k++) {
            Break x = r.breaks.get(k);
            b.append(k == 0 ? "\n" : ",\n");
            b.append("    {\"id\": ").append(str(x.id)).append(", \"type\": ").append(str(x.type.name()))
                    .append(", \"label\": ").append(str(x.type.label)).append(", \"severity\": ")
                    .append(str(x.severity.name())).append(", \"amount\": ").append(amt(x.amount, ccy))
                    .append(", \"valueDate\": ").append(str(x.valueDate)).append(", \"ageDays\": ").append(x.ageDays)
                    .append(", \"aging\": ").append(str(x.agingBucket)).append(", \"owner\": ")
                    .append(str(x.type.owner)).append(", \"action\": ").append(str(x.type.action))
                    .append(", \"reason\": ").append(str(x.reason)).append(", \"reference\": ").append(str(x.reference))
                    .append(", \"counterparty\": ").append(str(x.counterparty)).append(", \"statementIds\": ")
                    .append(list(x.statementIds)).append(", \"ledgerIds\": ").append(list(x.ledgerIds))
                    .append(", \"candidates\": ").append(list(x.candidates)).append("}");
        }
        b.append(r.breaks.isEmpty() ? "],\n" : "\n  ],\n");
        b.append("  \"matches\": [");
        for (int k = 0; k < r.matches.size(); k++) {
            Match m = r.matches.get(k);
            b.append(k == 0 ? "\n" : ",\n");
            b.append("    {\"id\": ").append(str(m.id)).append(", \"rule\": ").append(str(m.rule.name()))
                    .append(", \"confidence\": ").append(m.confidence).append(", \"statementIds\": ")
                    .append(list(m.statementIds)).append(", \"ledgerIds\": ").append(list(m.ledgerIds))
                    .append(", \"difference\": ").append(amt(m.difference, ccy)).append(", \"explanation\": ")
                    .append(str(m.explanation)).append("}");
        }
        b.append(r.matches.isEmpty() ? "]\n" : "\n  ]\n");
        b.append("}\n");
        return b.toString();
    }

    static int aged(ReconResult r) {
        int n = 0;
        for (Break x : r.breaks) {
            if (x.ageDays > r.config.agedDays && x.type != BreakType.IN_TRANSIT) {
                n++;
            }
        }
        return n;
    }

    static long highValue(ReconResult r) {
        long sum = 0;
        for (Break x : r.breaks) {
            if (x.severity == Severity.HIGH) {
                sum += Math.abs(x.amount);
            }
        }
        return sum;
    }

    private static String amt(long minor, String ccy) {
        return "{\"minor\": " + minor + ", \"value\": " + str(Money.format(minor, ccy)) + "}";
    }

    private static String rules(Map<MatchRule, Integer> m) {
        StringBuilder b = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<MatchRule, Integer> e : m.entrySet()) {
            b.append(first ? "" : ", ").append(str(e.getKey().name())).append(": ").append(e.getValue());
            first = false;
        }
        return b.append("}").toString();
    }

    private static String types(Map<BreakType, Integer> m) {
        StringBuilder b = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<BreakType, Integer> e : m.entrySet()) {
            b.append(first ? "" : ", ").append(str(e.getKey().name())).append(": ").append(e.getValue());
            first = false;
        }
        return b.append("}").toString();
    }

    private static String list(List<String> ids) {
        StringBuilder b = new StringBuilder("[");
        for (int k = 0; k < ids.size(); k++) {
            b.append(k == 0 ? "" : ", ").append(str(ids.get(k)));
        }
        return b.append("]").toString();
    }

    public static String str(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                b.append("\\\"");
            } else if (c == '\\') {
                b.append("\\\\");
            } else if (c == '\n') {
                b.append("\\n");
            } else if (c == '\r') {
                b.append("\\r");
            } else if (c == '\t') {
                b.append("\\t");
            } else if (c < 0x20) {
                String hex = Integer.toHexString(c);
                b.append("\\u");
                for (int k = hex.length(); k < 4; k++) {
                    b.append('0');
                }
                b.append(hex);
            } else {
                b.append(c);
            }
        }
        return b.append('"').toString();
    }
}
