package com.n3h4a.recon.web;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.n3h4a.recon.report.ReconJson;

/**
 * Runs on the JVM, not in the browser: generates sample statements and reconciles them in both formats, so
 * scripts/check-js-parity.mjs can confirm the JavaScript build produces byte-for-byte the same files and the
 * same reconciliation. Usage: ParityFixtures &lt;out.json&gt;
 */
public final class ParityFixtures {

    /** Seeds, sizes and currencies covered by the parity check. */
    public static final int[][] CASES = { { 1, 300 }, { 2, 800 }, { 3, 50 }, { 42, 300 }, { 977, 1500 } };
    public static final String[] CURRENCIES = { "EUR", "USD", "JPY", "EUR", "KWD" };

    private ParityFixtures() {
    }

    public static void main(String[] args) throws IOException {
        StringBuilder b = new StringBuilder("{");
        for (int k = 0; k < CASES.length; k++) {
            int seed = CASES[k][0];
            int cases = CASES[k][1];
            String ccy = CURRENCIES[k];
            String generated = WebMain.generate(seed, cases, ccy);
            String key = seed + "-" + cases + "-" + ccy;
            // re-derive the files from the generated JSON the same way the page does
            String camt = field(generated, "camt053");
            String mt940 = field(generated, "mt940");
            String ledger = field(generated, "ledger");
            b.append(k == 0 ? "\n" : ",\n").append(ReconJson.str(key)).append(": {\"generated\": ")
                    .append(ReconJson.str(generated)).append(", \"camt053\": ")
                    .append(ReconJson.str(WebMain.reconcile(camt, ledger, 2, "", 5))).append(", \"mt940\": ")
                    .append(ReconJson.str(WebMain.reconcile(mt940, ledger, 3, "75", 4))).append("}");
        }
        Files.writeString(Path.of(args[0]), b.append("\n}\n").toString());
        System.out.println("Wrote Java results for " + CASES.length + " generated scenarios");
    }

    /** Reads back one string field of the generate() JSON (only handles the escapes ReconJson.str writes). */
    static String field(String json, String name) {
        int i = json.indexOf("\"" + name + "\": \"") + name.length() + 5;
        StringBuilder b = new StringBuilder();
        while (json.charAt(i) != '"') {
            char c = json.charAt(i++);
            if (c != '\\') {
                b.append(c);
                continue;
            }
            char n = json.charAt(i++);
            switch (n) {
                case 'n' -> b.append('\n');
                case 'r' -> b.append('\r');
                case 't' -> b.append('\t');
                case 'u' -> {
                    b.append((char) Integer.parseInt(json.substring(i, i + 4), 16));
                    i += 4;
                }
                default -> b.append(n);
            }
        }
        return b.toString();
    }
}
