package com.n3h4a.recon.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Drives the command line end to end: generate files, reconcile them in each format, gate on severity. */
class MainTest {

    @TempDir
    Path dir;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        out.reset();
        err.reset();
        return Main.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    private String stdout() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private void generate(String... extra) {
        String[] args = new String[extra.length + 2];
        args[0] = "generate";
        System.arraycopy(extra, 0, args, 1, extra.length);
        args[args.length - 1] = dir.toString();
        assertThat(run(args)).isZero();
    }

    @Test
    void generatedFilesReconcileWithBothControlsPassing() {
        generate("--seed", "7", "--cases", "200");
        assertThat(stdout()).contains("200 planted cases, seed 7");
        int code = run(dir.resolve("statement.camt053.xml").toString(), dir.resolve("ledger.csv").toString());
        assertThat(stdout())
                .contains("PASS  Statement adds up")
                .contains("PASS  Difference fully explained")
                .contains("EXACT_REFERENCE")
                .contains("Open breaks:");
        assertThat(code).isIn(0, 1);
    }

    @Test
    void camtAndMt940GiveTheSameAnswer() throws Exception {
        generate("--seed", "11", "--cases", "150");
        run("--format", "json", dir.resolve("statement.camt053.xml").toString(), dir.resolve("ledger.csv").toString());
        String camt = stdout();
        run("--format", "json", dir.resolve("statement.mt940.txt").toString(), dir.resolve("ledger.csv").toString());
        String mt940 = stdout();
        assertThat(summary(camt)).isEqualTo(summary(mt940));
        assertThat(Files.size(dir.resolve("ledger.csv"))).isPositive();
    }

    private static String summary(String json) {
        int s = json.indexOf("\"controls\"");
        return json.substring(s, json.indexOf("\"config\""));
    }

    @Test
    void failOnControlsTheExitCode() {
        generate("--seed", "3", "--cases", "400");
        String st = dir.resolve("statement.mt940.txt").toString();
        String led = dir.resolve("ledger.csv").toString();
        assertThat(run(st, led)).isEqualTo(1);
        assertThat(run("--fail-on", "none", st, led)).isZero();
    }

    @Test
    void csvListsEveryOpenBreak() {
        generate("--seed", "5", "--cases", "300");
        run("--format", "json", dir.resolve("statement.camt053.xml").toString(), dir.resolve("ledger.csv").toString());
        String json = stdout();
        String open = json.substring(json.indexOf("\"openBreaks\": ") + 14);
        int breaks = Integer.parseInt(open.substring(0, open.indexOf(',')));
        run("--format", "csv", dir.resolve("statement.camt053.xml").toString(), dir.resolve("ledger.csv").toString());
        String[] lines = stdout().split("\n");
        assertThat(lines[0]).startsWith("break_id,severity,type,amount");
        assertThat(lines).hasSize(breaks + 1);
    }

    @Test
    void writesToAFile() throws Exception {
        generate("--cases", "50");
        Path report = dir.resolve("out/report.json");
        run("--output", report.toString(), "--format", "json", "--fail-on", "none",
                dir.resolve("statement.camt053.xml").toString(), dir.resolve("ledger.csv").toString());
        assertThat(stdout()).startsWith("Report written to");
        assertThat(Files.readString(report)).contains("\"tool\": \"nostro-recon\"");
    }

    @Test
    void brokenStatementFailsTheIntegrityControl() throws Exception {
        generate("--seed", "9", "--cases", "60");
        Path camt = dir.resolve("statement.camt053.xml");
        String xml = Files.readString(camt);
        int clbd = xml.indexOf("<Cd>CLBD</Cd>");
        int amt = xml.indexOf("Ccy=", clbd);
        int close = xml.indexOf('>', amt) + 1;
        String tampered = xml.substring(0, close) + "1" + xml.substring(close);
        Files.writeString(camt, tampered);
        assertThat(run("--fail-on", "none", camt.toString(), dir.resolve("ledger.csv").toString())).isEqualTo(1);
        assertThat(stdout()).contains("FAIL  Statement adds up");
    }

    @Test
    void evaluateScoresAgainstTheAnswerKey() {
        assertThat(run("evaluate", "--runs", "3", "--cases", "300")).isZero();
        assertThat(stdout()).contains("Match precision").contains("Proof failures    0");
    }

    @Test
    void usageErrors() {
        assertThat(run()).isEqualTo(2);
        assertThat(run("--format", "pdf", "a", "b")).isEqualTo(2);
        assertThat(run("--fail-on", "urgent", "a", "b")).isEqualTo(2);
        assertThat(run("missing.xml", "missing.csv")).isEqualTo(2);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("missing.xml");
        assertThat(run("--version")).isZero();
        assertThat(stdout()).contains("nostro-recon 0.1.0");
    }
}
