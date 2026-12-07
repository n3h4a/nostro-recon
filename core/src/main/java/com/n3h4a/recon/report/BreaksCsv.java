package com.n3h4a.recon.report;

import com.n3h4a.recon.engine.Break;
import com.n3h4a.recon.engine.ReconResult;
import com.n3h4a.recon.model.Money;

/** Open breaks as CSV, the shape a case-management or workflow tool imports. */
public final class BreaksCsv {

    private BreaksCsv() {
    }

    public static String render(ReconResult r) {
        StringBuilder b = new StringBuilder(
                "break_id,severity,type,amount,currency,value_date,age_days,aging,owner,reference,counterparty,"
                        + "statement_ids,ledger_ids,candidates,reason,action\n");
        for (Break x : r.breaks) {
            b.append(x.id).append(',').append(x.severity).append(',').append(x.type).append(',')
                    .append(Money.format(x.amount, x.currency)).append(',').append(x.currency).append(',')
                    .append(x.valueDate).append(',').append(x.ageDays).append(',').append(q(x.agingBucket)).append(',')
                    .append(q(x.type.owner)).append(',').append(q(x.reference)).append(',').append(q(x.counterparty))
                    .append(',').append(q(String.join(" ", x.statementIds))).append(',')
                    .append(q(String.join(" ", x.ledgerIds))).append(',').append(q(String.join(" ", x.candidates)))
                    .append(',').append(q(x.reason)).append(',').append(q(x.type.action)).append('\n');
        }
        return b.toString();
    }

    private static String q(String v) {
        if (v.indexOf(',') < 0 && v.indexOf('"') < 0 && v.indexOf('\n') < 0) {
            return v;
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }
}
