package com.n3h4a.recon.cli;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import com.n3h4a.recon.engine.ReconConfig;
import com.n3h4a.recon.engine.ReconResult;
import com.n3h4a.recon.engine.Reconciler;
import com.n3h4a.recon.engine.Severity;
import com.n3h4a.recon.generate.Evaluation;
import com.n3h4a.recon.generate.ScenarioGenerator;
import com.n3h4a.recon.generate.ScenarioGenerator.Scenario;
import com.n3h4a.recon.generate.Writers;
import com.n3h4a.recon.model.Day;
import com.n3h4a.recon.model.LedgerEntry;
import com.n3h4a.recon.model.Money;
import com.n3h4a.recon.model.Statement;
import com.n3h4a.recon.parse.LedgerCsvParser;
import com.n3h4a.recon.parse.ParseException;
import com.n3h4a.recon.parse.StatementReader;
import com.n3h4a.recon.report.BreaksCsv;
import com.n3h4a.recon.report.ReconJson;
import com.n3h4a.recon.report.TextReport;

/**
 * Command line.
 *
 * <pre>
 * nostro-recon [options] &lt;statement (camt.053 or MT940)&gt; &lt;ledger.csv&gt;
 * nostro-recon generate [--seed n] [--cases n] [--date yyyy-mm-dd] [--currency ccy] &lt;dir&gt;
 * nostro-recon evaluate [--runs n] [--cases n] [--seed n]
 * </pre>
 *
 * Exit code 0 when the controls pass and no break reaches {@code --fail-on}, 1 when one does, 2 on a usage or
 * file error, so it can gate an end-of-day job.
 */
public final class Main {

    public static final String VERSION = "0.1.0";

    private static final String USAGE = """
            Usage:
              nostro-recon [options] <statement> <ledger.csv>
              nostro-recon generate [--seed n] [--cases n] [--date yyyy-mm-dd] [--currency EUR] <dir>
              nostro-recon evaluate [--runs n] [--cases n] [--seed n]

            Reconciles a correspondent bank statement (ISO 20022 camt.053 or SWIFT MT940, detected
            automatically) against the internal ledger for the nostro account, explains every
            difference as a break with an owner and an action, and proves the explanation adds up.

            Options:
              --format <text|json|csv>          Output: text report, full JSON, or open breaks as CSV (default: text)
              --output <file>                   Write the report to a file instead of stdout
              --fail-on <high|medium|low|none>  Exit 1 if a break is at least this severe (default: high)
              --date-window <days>              Business days a value date may differ (default: 2)
              --charge-tolerance <amount>       Largest fee the correspondent may deduct (default: 50.00)
              --aged-days <days>                Age after which a break is escalated (default: 5)
              --max-breaks <n>                  Breaks listed in the text report (default: 25)
              --version                         Print the version and exit
              --help                            Print this help and exit
            """;

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length > 0 && args[0].equals("generate")) {
            return generate(args, out, err);
        }
        if (args.length > 0 && args[0].equals("evaluate")) {
            return evaluate(args, out, err);
        }
        String format = "text";
        Path output = null;
        Severity failOn = Severity.HIGH;
        boolean failOnNone = false;
        int maxBreaks = 25;
        ReconConfig cfg = new ReconConfig();
        String chargeTolerance = null;
        Path[] files = new Path[2];
        int nFiles = 0;
        try {
            for (int i = 0; i < args.length; i++) {
                String a = args[i];
                switch (a) {
                    case "--help", "-h" -> {
                        out.print(USAGE);
                        return 0;
                    }
                    case "--version" -> {
                        out.println("nostro-recon " + VERSION);
                        return 0;
                    }
                    case "--format", "--output", "--fail-on", "--date-window", "--charge-tolerance", "--aged-days",
                            "--max-breaks" -> {
                        if (i + 1 >= args.length) {
                            err.println("Missing value for " + a);
                            return 2;
                        }
                        String v = args[++i];
                        switch (a) {
                            case "--format" -> {
                                format = v.toLowerCase(Locale.ROOT);
                                if (!List.of("text", "json", "csv").contains(format)) {
                                    err.println("Unknown format: " + v);
                                    return 2;
                                }
                            }
                            case "--output" -> output = Path.of(v);
                            case "--fail-on" -> {
                                if (v.equalsIgnoreCase("none")) {
                                    failOnNone = true;
                                } else {
                                    failOn = Severity.valueOf(v.toUpperCase(Locale.ROOT));
                                }
                            }
                            case "--date-window" -> cfg.dateWindowDays = nonNegative(a, v);
                            case "--aged-days" -> cfg.agedDays = nonNegative(a, v);
                            case "--max-breaks" -> maxBreaks = nonNegative(a, v);
                            default -> chargeTolerance = v;
                        }
                    }
                    default -> {
                        if (a.startsWith("-")) {
                            err.println("Unknown option: " + a + "\n");
                            err.print(USAGE);
                            return 2;
                        }
                        if (nFiles == 2) {
                            err.println("Expected two files: a statement and a ledger CSV");
                            return 2;
                        }
                        files[nFiles++] = Path.of(a);
                    }
                }
            }
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage().startsWith("No enum") ? "Unknown severity for --fail-on" : e.getMessage());
            return 2;
        }
        if (nFiles != 2) {
            err.print(USAGE);
            return 2;
        }

        Statement statement;
        List<LedgerEntry> ledger;
        try {
            List<Statement> statements = StatementReader.read(read(files[0]));
            if (statements.size() != 1) {
                err.println(files[0] + " holds " + statements.size() + " statements; reconcile one account at a time");
                return 2;
            }
            statement = statements.get(0);
            ledger = LedgerCsvParser.parse(read(files[1]));
        } catch (IOException e) {
            err.println("Could not read " + e.getMessage());
            return 2;
        } catch (ParseException e) {
            err.println(e.getMessage());
            return 2;
        }
        if (chargeTolerance != null) {
            try {
                cfg.chargeTolerance = Money.parse(chargeTolerance, statement.currency, false);
            } catch (RuntimeException e) {
                err.println("Bad --charge-tolerance: " + chargeTolerance);
                return 2;
            }
        }

        ReconResult result = Reconciler.run(statement, ledger, cfg);
        String rendered = switch (format) {
            case "json" -> ReconJson.render(result, VERSION);
            case "csv" -> BreaksCsv.render(result);
            default -> TextReport.render(result, maxBreaks);
        };
        if (output != null) {
            try {
                write(output, rendered);
            } catch (IOException e) {
                err.println("Could not write " + output + ": " + e.getMessage());
                return 2;
            }
            out.println("Report written to " + output + " - " + result.breaks.size() + " open breaks, "
                    + result.count(Severity.HIGH) + " high");
        } else {
            out.print(rendered);
        }
        boolean controlsFail = !result.statementIntegrityOk() || !result.differenceExplained();
        boolean severe = false;
        if (!failOnNone) {
            for (var b : result.breaks) {
                if (b.severity.ordinal() <= failOn.ordinal()) {
                    severe = true;
                }
            }
        }
        return controlsFail || severe ? 1 : 0;
    }

    private static int generate(String[] args, PrintStream out, PrintStream err) {
        long seed = 42;
        int cases = 300;
        Day date = Day.of(2026, 11, 27);
        String currency = "EUR";
        Path dir = null;
        try {
            for (int i = 1; i < args.length; i++) {
                String a = args[i];
                if (a.startsWith("--")) {
                    if (i + 1 >= args.length) {
                        err.println("Missing value for " + a);
                        return 2;
                    }
                    String v = args[++i];
                    switch (a) {
                        case "--seed" -> seed = Long.parseLong(v);
                        case "--cases" -> cases = nonNegative(a, v);
                        case "--date" -> date = Day.parse(v);
                        case "--currency" -> currency = v.toUpperCase(Locale.ROOT);
                        default -> {
                            err.println("Unknown option: " + a);
                            return 2;
                        }
                    }
                } else {
                    dir = Path.of(a);
                }
            }
        } catch (RuntimeException e) {
            err.println("Bad value: " + e.getMessage());
            return 2;
        }
        if (dir == null) {
            err.print(USAGE);
            return 2;
        }
        Scenario s = ScenarioGenerator.generate(seed, cases, date, currency);
        try {
            write(dir.resolve("statement.camt053.xml"), Writers.camt053(s.statement));
            write(dir.resolve("statement.mt940.txt"), Writers.mt940(s.statement));
            write(dir.resolve("ledger.csv"), Writers.ledgerCsv(s.ledger));
        } catch (IOException e) {
            err.println("Could not write to " + dir + ": " + e.getMessage());
            return 2;
        }
        out.println("Wrote " + s.statement.entries.size() + " statement entries and " + s.ledger.size()
                + " ledger entries (" + cases + " planted cases, seed " + seed + ") to " + dir);
        return 0;
    }

    private static int evaluate(String[] args, PrintStream out, PrintStream err) {
        int runs = 20;
        int cases = 1000;
        long seed = 1;
        try {
            for (int i = 1; i < args.length; i++) {
                if (i + 1 >= args.length) {
                    err.println("Missing value for " + args[i]);
                    return 2;
                }
                String a = args[i];
                String v = args[++i];
                switch (a) {
                    case "--runs" -> runs = nonNegative(a, v);
                    case "--cases" -> cases = nonNegative(a, v);
                    case "--seed" -> seed = Long.parseLong(v);
                    default -> {
                        err.println("Unknown option: " + a);
                        return 2;
                    }
                }
            }
        } catch (RuntimeException e) {
            err.println("Bad value: " + e.getMessage());
            return 2;
        }
        long found = 0;
        long correct = 0;
        long expected = 0;
        long breakItems = 0;
        long classified = 0;
        int proofFailures = 0;
        long slowest = 0;
        Day base = Day.of(2026, 11, 27);
        for (int k = 0; k < runs; k++) {
            String ccy = k % 3 == 2 ? "USD" : "EUR";
            Scenario s = ScenarioGenerator.generate(seed + k, cases, base.plusBusinessDays(-k), ccy);
            long t0 = System.nanoTime();
            ReconResult r = Reconciler.run(s.statement, s.ledger, new ReconConfig());
            slowest = Math.max(slowest, (System.nanoTime() - t0) / 1_000_000);
            Evaluation e = Evaluation.of(s, r);
            found += e.foundGroups;
            correct += e.correctGroups;
            expected += e.expectedGroups;
            breakItems += e.expectedBreakItems;
            classified += e.correctlyClassified;
            if (!r.statementIntegrityOk() || !r.differenceExplained()) {
                proofFailures++;
            }
        }
        out.println("Evaluated " + runs + " generated statements of " + cases + " cases each (seeds " + seed + ".."
                + (seed + runs - 1) + "), scored against the planted answer key");
        out.println("  Match precision   " + ratio(correct, found));
        out.println("  Match recall      " + ratio(correct, expected));
        out.println("  Break accuracy    " + ratio(classified, breakItems));
        out.println("  Proof failures    " + proofFailures);
        out.println("  Slowest run       " + slowest + " ms");
        return 0;
    }

    private static String ratio(long a, long b) {
        double p = b == 0 ? 1 : (double) a / b;
        return String.format(Locale.ROOT, "%.3f%%  (%d / %d)", p * 100, a, b);
    }

    private static int nonNegative(String option, String v) {
        try {
            int n = Integer.parseInt(v);
            if (n >= 0) {
                return n;
            }
        } catch (NumberFormatException e) {
            // fall through
        }
        throw new IllegalArgumentException("Bad value for " + option + ": " + v);
    }

    private static String read(Path p) throws IOException {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (java.nio.charset.MalformedInputException e) {
            return new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1);
        } catch (IOException e) {
            throw new IOException(p + ": " + e.getMessage(), e);
        }
    }

    private static void write(Path p, String content) throws IOException {
        if (p.toAbsolutePath().getParent() != null) {
            Files.createDirectories(p.toAbsolutePath().getParent());
        }
        Files.writeString(p, content, StandardCharsets.UTF_8);
    }
}
