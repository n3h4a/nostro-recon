package com.n3h4a.recon.web;

import java.util.List;

import org.teavm.jso.JSBody;
import org.teavm.jso.JSFunctor;
import org.teavm.jso.JSObject;

import com.n3h4a.recon.engine.ReconConfig;
import com.n3h4a.recon.engine.Reconciler;
import com.n3h4a.recon.generate.ScenarioGenerator;
import com.n3h4a.recon.generate.ScenarioGenerator.Scenario;
import com.n3h4a.recon.generate.Writers;
import com.n3h4a.recon.model.Day;
import com.n3h4a.recon.model.LedgerEntry;
import com.n3h4a.recon.model.Statement;
import com.n3h4a.recon.parse.LedgerCsvParser;
import com.n3h4a.recon.parse.ParseException;
import com.n3h4a.recon.parse.StatementReader;
import com.n3h4a.recon.report.BreaksCsv;
import com.n3h4a.recon.report.ReconJson;

/**
 * Browser entry point. TeaVM compiles this, with the unchanged Java engine, to JavaScript, so the dashboard
 * reconciles with exactly the same rules as the command line, and nothing leaves the browser.
 */
public final class WebMain {

    public static final String VERSION = "0.1.0";

    /** The business day the sample statements are dated, fixed so every visitor sees the same sample. */
    public static final Day SAMPLE_DATE = Day.of(2026, 11, 27);

    private WebMain() {
    }

    @JSFunctor
    public interface ReconcileFunction extends JSObject {
        String reconcile(String statement, String ledgerCsv, int dateWindowDays, String chargeTolerance,
                int agedDays);
    }

    @JSFunctor
    public interface GenerateFunction extends JSObject {
        String generate(int seed, int cases, String currency);
    }

    @JSFunctor
    public interface CsvFunction extends JSObject {
        String breaksCsv(String statement, String ledgerCsv, int dateWindowDays, String chargeTolerance,
                int agedDays);
    }

    @JSBody(params = { "r", "g", "c" }, script = "window.nostroRecon = {reconcile: r, generate: g, breaksCsv: c};")
    private static native void export(ReconcileFunction r, GenerateFunction g, CsvFunction c);

    public static void main(String[] args) {
        export(WebMain::reconcile, WebMain::generate, WebMain::breaksCsv);
    }

    public static String reconcile(String statement, String ledgerCsv, int dateWindowDays, String chargeTolerance,
            int agedDays) {
        try {
            return ReconJson.render(run(statement, ledgerCsv, dateWindowDays, chargeTolerance, agedDays), VERSION);
        } catch (RuntimeException e) {
            return error(e);
        }
    }

    public static String breaksCsv(String statement, String ledgerCsv, int dateWindowDays, String chargeTolerance,
            int agedDays) {
        try {
            return BreaksCsv.render(run(statement, ledgerCsv, dateWindowDays, chargeTolerance, agedDays));
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static com.n3h4a.recon.engine.ReconResult run(String statement, String ledgerCsv, int dateWindowDays,
            String chargeTolerance, int agedDays) {
        List<Statement> statements = StatementReader.read(statement);
        if (statements.size() != 1) {
            throw new ParseException("The file holds " + statements.size()
                    + " statements; reconcile one account at a time", 1);
        }
        Statement st = statements.get(0);
        List<LedgerEntry> ledger = LedgerCsvParser.parse(ledgerCsv);
        ReconConfig cfg = new ReconConfig();
        cfg.dateWindowDays = dateWindowDays;
        cfg.agedDays = agedDays;
        if (chargeTolerance != null && !chargeTolerance.isEmpty()) {
            cfg.chargeTolerance = com.n3h4a.recon.model.Money.parse(chargeTolerance, st.currency, false);
        }
        return Reconciler.run(st, ledger, cfg);
    }

    /** A generated sample: the statement in both formats, the ledger, and how many of each case were planted. */
    public static String generate(int seed, int cases, String currency) {
        Scenario s = ScenarioGenerator.generate(seed, cases, SAMPLE_DATE, currency);
        StringBuilder planted = new StringBuilder("{");
        boolean first = true;
        for (var e : s.caseCounts.entrySet()) {
            planted.append(first ? "" : ", ").append(ReconJson.str(e.getKey().name())).append(": ")
                    .append(e.getValue());
            first = false;
        }
        planted.append('}');
        return "{\"camt053\": " + ReconJson.str(Writers.camt053(s.statement)) + ", \"mt940\": "
                + ReconJson.str(Writers.mt940(s.statement)) + ", \"ledger\": "
                + ReconJson.str(Writers.ledgerCsv(s.ledger)) + ", \"planted\": " + planted + "}";
    }

    static String error(RuntimeException e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return "{\"error\": " + ReconJson.str(msg) + "}";
    }
}
