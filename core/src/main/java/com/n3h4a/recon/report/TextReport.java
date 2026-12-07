package com.n3h4a.recon.report;

import java.util.Map;

import com.n3h4a.recon.engine.Break;
import com.n3h4a.recon.engine.BreakType;
import com.n3h4a.recon.engine.MatchRule;
import com.n3h4a.recon.engine.ReconResult;
import com.n3h4a.recon.engine.Severity;
import com.n3h4a.recon.model.Money;
import com.n3h4a.recon.model.Statement;

/** The report a reconciler reads in a terminal: the two controls first, then what is open and who owns it. */
public final class TextReport {

    private TextReport() {
    }

    public static String render(ReconResult r, int maxBreaks) {
        Statement st = r.statement;
        String ccy = st.currency;
        StringBuilder b = new StringBuilder();
        b.append("Nostro reconciliation  ").append(st.account).append("  ").append(ccy).append("  statement ")
                .append(st.statementId).append(" (").append(st.closingDate).append(")\n");
        b.append(st.entries.size()).append(" statement entries, ").append(r.ledgerEntries).append(" ledger entries");
        if (r.ledgerOtherCurrency > 0) {
            b.append(" (").append(r.ledgerOtherCurrency).append(" in other currencies left out)");
        }
        b.append("\n\nControls\n");
        b.append("  ").append(r.statementIntegrityOk() ? "PASS" : "FAIL").append("  Statement adds up: opening ")
                .append(Money.display(st.openingBalance, ccy)).append(" + entries ")
                .append(Money.display(r.statementMovement, ccy)).append(" = closing ")
                .append(Money.display(st.closingBalance, ccy));
        if (!r.statementIntegrityOk()) {
            b.append("  (off by ").append(Money.display(st.integrityDifference(), ccy)).append(")");
        }
        b.append('\n');
        b.append("  ").append(r.differenceExplained() ? "PASS" : "FAIL")
                .append("  Difference fully explained: statement - ledger = ")
                .append(Money.display(r.difference(), ccy)).append(", open breaks account for ")
                .append(Money.display(r.explained(), ccy)).append('\n');

        b.append("\nMatching\n");
        b.append("  ").append(r.statementEntriesMatched()).append(" of ").append(st.entries.size())
                .append(" statement entries matched automatically (").append(pct(r.autoMatchRate())).append(")\n");
        for (Map.Entry<MatchRule, Integer> e : r.matchesByRule().entrySet()) {
            b.append("  ").append(pad(String.valueOf(e.getValue()), 7, true)).append("  ").append(e.getKey().name())
                    .append('\n');
        }

        b.append("\nOpen breaks: ").append(r.breaks.size()).append("  (").append(r.count(Severity.HIGH))
                .append(" high, ").append(r.count(Severity.MEDIUM)).append(" medium, ").append(r.count(Severity.LOW))
                .append(" low)\n");
        for (Map.Entry<BreakType, Integer> e : r.breaksByType().entrySet()) {
            b.append("  ").append(pad(String.valueOf(e.getValue()), 7, true)).append("  ")
                    .append(pad(e.getKey().label, 52, false)).append(e.getKey().owner).append('\n');
        }
        if (!r.breaks.isEmpty()) {
            b.append("\n  ").append(pad("ID", 7, false)).append(pad("SEV", 8, false)).append(pad("AMOUNT", 18, true))
                    .append("  ").append(pad("VALUE DATE", 12, false)).append(pad("AGE", 5, true)).append("  ")
                    .append("BREAK / REASON\n");
            int shown = 0;
            for (Severity sev : Severity.values()) {
                for (Break x : r.breaks) {
                    if (x.severity != sev || shown >= maxBreaks) {
                        continue;
                    }
                    shown++;
                    b.append("  ").append(pad(x.id, 7, false)).append(pad(x.severity.name(), 8, false))
                            .append(pad(Money.display(x.amount, ccy), 18, true)).append("  ")
                            .append(pad(x.valueDate, 12, false)).append(pad(x.ageDays + "d", 5, true)).append("  ")
                            .append(x.type.label).append('\n');
                    b.append(pad("", 54, false)).append(x.reason).append('\n');
                }
            }
            if (r.breaks.size() > shown) {
                b.append("  ... ").append(r.breaks.size() - shown)
                        .append(" more (use --format csv or json for the full list)\n");
            }
        }
        return b.toString();
    }

    static String pct(double v) {
        long tenths = Math.round(v * 10);
        return (tenths / 10) + "." + (tenths % 10) + "%";
    }

    static String pad(String s, int width, boolean right) {
        if (s.length() >= width) {
            return right ? s : s + " ";
        }
        StringBuilder b = new StringBuilder();
        if (right) {
            for (int k = s.length(); k < width; k++) {
                b.append(' ');
            }
            return b.append(s).toString();
        }
        b.append(s);
        for (int k = s.length(); k < width; k++) {
            b.append(' ');
        }
        return b.toString();
    }
}
