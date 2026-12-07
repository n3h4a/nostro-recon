package com.n3h4a.recon.generate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.n3h4a.recon.model.Day;
import com.n3h4a.recon.model.LedgerEntry;
import com.n3h4a.recon.model.Side;
import com.n3h4a.recon.model.Statement;
import com.n3h4a.recon.model.StatementEntry;

/**
 * Generates a realistic week on a nostro account: a correspondent's statement, our ledger, and the right answer
 * for every item. Most payments are clean; the rest carry the exceptions reconciliation teams see every day, in
 * roughly the proportions they see them.
 *
 * <p>Because the generator knows the answer, the engine's accuracy can be measured rather than claimed. The data is
 * synthetic: real nostro data is confidential.
 */
public final class ScenarioGenerator {

    /** The kinds of case the generator plants, and how often (per 1,000 cases). */
    public enum Case {
        CLEAN(600), DATE_SHIFTED(80), REFERENCE_REFORMATTED(40), REFERENCE_TYPO(45), REFERENCE_DROPPED(55),
        CHARGES_DEDUCTED(40), BULK_SETTLEMENT(25), PARTIAL_RECEIPTS(10), DUPLICATE_ON_STATEMENT(10),
        DUPLICATE_IN_LEDGER(10), UNBOOKED_CHARGE(20), UNBOOKED_INTEREST(5), UNIDENTIFIED_RECEIPT(15),
        UNEXPECTED_DEBIT(5), MISSING_ON_STATEMENT(20), IN_TRANSIT(30), SAME_AMOUNT_TWINS(15),
        TRUE_AMBIGUITY(5);

        final int weight;

        Case(int weight) {
            this.weight = weight;
        }
    }

    private static final String[] PARTIES = {
        "Muller und Sohn GmbH", "Acme Supplies SA", "Rossi Trasporti SpA", "Nordic Timber AB", "Hansen Shipping A/S",
        "Iberia Foods SL", "Dupont Chimie SAS", "Van der Berg BV", "Kowalski Logistics", "Schneider Elektro AG",
        "Bianchi Moda Srl", "Lindqvist Pharma AB", "Oceanic Freight Ltd", "Alpine Textiles GmbH", "Costa Vinhos Lda",
        "Baltic Steel OU", "Danube Agro Kft", "Helvetia Instruments AG", "Atlas Engineering NV", "Celtic Dairy Ltd",
        "Jaipur Gems Exports", "Rajasthan Handicrafts", "Pune Auto Components", "Chennai Textiles Ltd",
        "Fjord Seafood AS", "Vienna Office Supply", "Prague Glassworks", "Lisbon Ceramics SA", "Athens Olive Co",
        "Krakow Software", "Tallinn Data OU", "Riga Wood SIA", "Vilnius Metals UAB", "Sofia Pharma AD",
        "Bucharest Grain SA", "Zagreb Marine dd", "Ljubljana Tools doo", "Bratislava Auto as", "Budapest Print Kft",
        "Brussels Chocolate NV"
    };

    /** A generated week: the two inputs plus the answer key. */
    public static final class Scenario {
        public final Statement statement;
        public final List<LedgerEntry> ledger;
        /** Groups that belong together: canonical "statementIds|ledgerIds". */
        public final List<String> expectedPairs;
        /** Items that should stay open, and the break type they should get. */
        public final Map<String, String> expectedBreaks;
        public final Map<Case, Integer> caseCounts;
        /**
         * Identical copies (a duplicated payment): it does not matter which copy is matched and which is flagged
         * as the duplicate, so each copy maps to one canonical id before answers are compared.
         */
        public final Map<String, String> interchangeable;

        Scenario(Statement statement, List<LedgerEntry> ledger, List<String> expectedPairs,
                 Map<String, String> expectedBreaks, Map<Case, Integer> caseCounts,
                 Map<String, String> interchangeable) {
            this.statement = statement;
            this.ledger = ledger;
            this.expectedPairs = expectedPairs;
            this.expectedBreaks = expectedBreaks;
            this.caseCounts = caseCounts;
            this.interchangeable = interchangeable;
        }
    }

    private long seed;
    private final Day statementDate;
    private final String currency;
    private final List<StatementEntry> statement = new ArrayList<>();
    private final List<LedgerEntry> ledger = new ArrayList<>();
    private final List<String> pairs = new ArrayList<>();
    private final Map<String, String> breaks = new HashMap<>();
    private final Map<Case, Integer> counts = new java.util.TreeMap<>();
    private final Map<String, String> interchangeable = new HashMap<>();
    private int bankSeq;
    private int ledgerSeq;
    private int refSeq;

    private ScenarioGenerator(long seed, Day statementDate, String currency) {
        this.seed = seed == 0 ? 0x9E3779B97F4A7C15L : seed;
        this.statementDate = statementDate;
        this.currency = currency;
        this.refSeq = 100 + (int) (Math.abs(seed) % 9000);
    }

    /**
     * @param cases how many cases (business events) to plant; a clean case is one statement and one ledger entry
     */
    public static Scenario generate(long seed, int cases, Day statementDate, String currency) {
        ScenarioGenerator g = new ScenarioGenerator(seed, statementDate, currency);
        for (int k = 0; k < cases; k++) {
            g.plant(g.pickCase());
        }
        g.shuffle();
        long opening = 50_000_000_00L + g.nextInt(900_000_00) * 100L;
        long movement = 0;
        for (StatementEntry e : g.statement) {
            movement += e.signed();
        }
        Statement st = new Statement("STMT-" + statementDate + "-" + currency, "DE89370400440532013000", currency,
                opening, statementDate.plusBusinessDays(-5), opening + movement, statementDate, g.statement);
        return new Scenario(st, g.ledger, g.pairs, g.breaks, g.counts, g.interchangeable);
    }

    // ---------------------------------------------------------------------------------------------

    private Case pickCase() {
        int total = 0;
        for (Case c : Case.values()) {
            total += c.weight;
        }
        int r = nextInt(total);
        for (Case c : Case.values()) {
            r -= c.weight;
            if (r < 0) {
                return c;
            }
        }
        return Case.CLEAN;
    }

    private void plant(Case c) {
        counts.merge(c, 1, Integer::sum);
        Side side = nextInt(100) < 60 ? Side.CREDIT : Side.DEBIT; // statement side
        String party = PARTIES[nextInt(PARTIES.length)];
        Day value = periodDay();
        long amount = amount();
        String ref = reference(side);
        switch (c) {
            case CLEAN -> pair(st(amount, side, value, ref, party), led(amount, side, value, ref, party));
            case DATE_SHIFTED -> {
                Day shifted = value.plusBusinessDays(nextInt(2) == 0 ? -1 : 1);
                pair(st(amount, side, value, ref, party), led(amount, side, shifted, ref, party));
            }
            case REFERENCE_REFORMATTED -> pair(st(amount, side, value, reformat(ref), party),
                    led(amount, side, value, ref, party));
            case REFERENCE_TYPO -> pair(st(amount, side, value, typo(ref), party), led(amount, side, value, ref, party));
            case REFERENCE_DROPPED -> pair(st(amount, side, value, "", party), led(amount, side, value, ref, party));
            case CHARGES_DEDUCTED -> {
                long fee = (5 + nextInt(31)) * 100L;
                long onStatement = side == Side.CREDIT ? amount - fee : amount + fee;
                pair(st(onStatement, side, value, ref, party), led(amount, side, value, ref, party));
            }
            case BULK_SETTLEMENT -> {
                int n = 2 + nextInt(3);
                String root = "BLK" + (refSeq++) + "W" + nextInt(10);
                List<String> lids = new ArrayList<>();
                long total = 0;
                for (int k = 0; k < n; k++) {
                    long part = amount() / 3 + 1_000;
                    total += part;
                    lids.add(led(part, side, value, root + "/" + (k + 1), party).id);
                }
                String sid = st(total, side, value, root, party).id;
                pairs.add(key(List.of(sid), lids));
            }
            case PARTIAL_RECEIPTS -> {
                int n = 2 + nextInt(2);
                List<String> sids = new ArrayList<>();
                long total = 0;
                for (int k = 0; k < n; k++) {
                    long part = amount() / 3 + 1_000;
                    total += part;
                    sids.add(st(part, Side.CREDIT, value, ref, party).id);
                }
                String lid = led(total, Side.CREDIT, value, ref, party).id;
                pairs.add(key(sids, List.of(lid)));
            }
            case DUPLICATE_ON_STATEMENT -> {
                StatementEntry first = st(amount, side, value, ref, party);
                pair(first, led(amount, side, value, ref, party));
                StatementEntry copy = st(amount, side, value, ref, party);
                breaks.put(copy.id, "DUPLICATE_ON_STATEMENT");
                interchangeable.put(copy.id, first.id);
                interchangeable.put(first.id, first.id);
            }
            case DUPLICATE_IN_LEDGER -> {
                LedgerEntry first = led(amount, side, value, ref, party);
                pair(st(amount, side, value, ref, party), first);
                LedgerEntry copy = led(amount, side, value, ref, party);
                breaks.put(copy.id, "DUPLICATE_IN_LEDGER");
                interchangeable.put(copy.id, first.id);
                interchangeable.put(first.id, first.id);
            }
            case UNBOOKED_CHARGE -> breaks.put(stTyped((10 + nextInt(140)) * 100L, Side.DEBIT, value, "", "",
                    "Account maintenance charges", "MDOP/CHRG").id, "UNBOOKED_CHARGE");
            case UNBOOKED_INTEREST -> breaks.put(stTyped((50 + nextInt(5000)) * 100L, Side.CREDIT, value, "", "",
                    "Credit interest for the period", "MDOP/INTR").id, "UNBOOKED_INTEREST");
            case UNIDENTIFIED_RECEIPT -> breaks.put(st(amount, Side.CREDIT, value, reference(Side.CREDIT), party).id,
                    "UNIDENTIFIED_RECEIPT");
            case UNEXPECTED_DEBIT -> breaks.put(st(amount, Side.DEBIT, value, reference(Side.DEBIT), party).id,
                    "UNEXPECTED_DEBIT");
            case MISSING_ON_STATEMENT -> breaks.put(
                    led(amount, side, statementDate.plusBusinessDays(-(3 + nextInt(10))), ref, party).id,
                    "MISSING_ON_STATEMENT");
            case IN_TRANSIT -> breaks.put(led(amount, side, statementDate.plusBusinessDays(nextInt(2)), ref, party).id,
                    "IN_TRANSIT");
            case SAME_AMOUNT_TWINS -> {
                long round = (1 + nextInt(50)) * 1_000_00L;
                String ref2 = reference(side);
                pair(st(round, side, value, ref, party), led(round, side, value, ref, party));
                pair(st(round, side, value, ref2, party), led(round, side, value, ref2, party));
            }
            case TRUE_AMBIGUITY -> {
                long round = (1 + nextInt(50)) * 1_000_00L + 77;
                String ref2 = reference(side);
                String s1 = st(round, side, value, "", party).id;
                String s2 = st(round, side, value, "", party).id;
                String l1 = led(round, side, value, ref, party).id;
                String l2 = led(round, side, value, ref2, party).id;
                for (String id : List.of(s1, s2, l1, l2)) {
                    breaks.put(id, "AMBIGUOUS");
                }
            }
            default -> throw new IllegalStateException(c.name());
        }
    }

    private StatementEntry st(long amount, Side side, Day value, String ref, String party) {
        String narrative = side == Side.CREDIT ? "Payment from " + party : "Payment to " + party;
        return stTyped(amount, side, value, ref, party, narrative, side == Side.CREDIT ? "RCDT/ESCT" : "ICDT/ESCT");
    }

    private StatementEntry stTyped(long amount, Side side, Day value, String ref, String party, String narrative,
                                   String code) {
        String id = "CB" + statementDate.toString().replace("-", "").substring(2) + pad(++bankSeq, 5);
        StatementEntry e = new StatementEntry(id, amount, currency, side, value, value, ref, id, party, narrative, code);
        statement.add(e);
        return e;
    }

    /** Ledger entry for a movement that appears on the statement as {@code statementSide}. */
    private LedgerEntry led(long amount, Side statementSide, Day value, String ref, String party) {
        String id = "L" + pad(++ledgerSeq, 6);
        LedgerEntry e = new LedgerEntry(id, amount, currency, statementSide.mirror(), value, ref, party,
                (statementSide == Side.CREDIT ? "Expected receipt from " : "Payment to ") + party);
        ledger.add(e);
        return e;
    }

    private void pair(StatementEntry s, LedgerEntry l) {
        pairs.add(key(List.of(s.id), List.of(l.id)));
    }

    /** Canonical form of a group, so that expected and actual groups compare as strings. */
    public static String key(List<String> statementIds, List<String> ledgerIds) {
        List<String> a = new ArrayList<>(statementIds);
        List<String> b = new ArrayList<>(ledgerIds);
        a.sort(null);
        b.sort(null);
        return String.join(",", a) + "|" + String.join(",", b);
    }

    private Day periodDay() {
        return statementDate.plusBusinessDays(-nextInt(5));
    }

    /** Log-uniform between 100 and 2,000,000, with a fifth of amounts round (round amounts collide most). */
    private long amount() {
        double exp = 2 + nextDouble() * 4.3;
        long whole = (long) Math.pow(10, exp);
        if (nextInt(5) == 0) {
            long unit = whole >= 100_000 ? 10_000 : whole >= 10_000 ? 1_000 : 100;
            return Math.max(unit, whole / unit * unit) * 100;
        }
        return whole * 100 + nextInt(100);
    }

    private String reference(Side side) {
        int n = refSeq++;
        return switch (nextInt(3)) {
            case 0 -> (side == Side.CREDIT ? "INV-" : "PAY-") + "2026-" + pad(n, 5);
            case 1 -> "E2E" + Long.toString(Math.abs(nextLong()) % 1_000_000_000L, 36).toUpperCase() + n;
            default -> "PO45" + pad(n, 7);
        };
    }

    /** How the same reference comes back from another bank: different case, separators or spacing. */
    private String reformat(String ref) {
        return switch (nextInt(3)) {
            case 0 -> ref.toLowerCase();
            case 1 -> ref.replace("-", "/");
            default -> ref.replace("-", "");
        };
    }

    /** One typing error: a character dropped, swapped with its neighbour, or replaced. */
    private String typo(String ref) {
        int p = 1 + nextInt(ref.length() - 2);
        char[] c = ref.toCharArray();
        return switch (nextInt(3)) {
            case 0 -> ref.substring(0, p) + ref.substring(p + 1);
            case 1 -> {
                char t = c[p];
                c[p] = c[p + 1];
                c[p + 1] = t;
                yield new String(c);
            }
            default -> {
                c[p] = Character.isDigit(c[p]) ? (char) ('0' + (c[p] - '0' + 1) % 10) : 'X';
                yield new String(c);
            }
        };
    }

    private void shuffle() {
        for (int i = statement.size() - 1; i > 0; i--) {
            int j = nextInt(i + 1);
            StatementEntry t = statement.get(i);
            statement.set(i, statement.get(j));
            statement.set(j, t);
        }
        for (int i = ledger.size() - 1; i > 0; i--) {
            int j = nextInt(i + 1);
            LedgerEntry t = ledger.get(i);
            ledger.set(i, ledger.get(j));
            ledger.set(j, t);
        }
    }

    // A small, portable random generator (xorshift64*), so the same seed gives the same week on the JVM and in
    // the browser.
    private long nextLong() {
        seed ^= seed >>> 12;
        seed ^= seed << 25;
        seed ^= seed >>> 27;
        return seed * 0x2545F4914F6CDD1DL;
    }

    private int nextInt(int bound) {
        return (int) Math.floorMod(nextLong() >>> 1, (long) bound);
    }

    private double nextDouble() {
        return (nextLong() >>> 11) * 0x1.0p-53;
    }

    private static String pad(int n, int width) {
        StringBuilder b = new StringBuilder(Integer.toString(n));
        while (b.length() < width) {
            b.insert(0, '0');
        }
        return b.toString();
    }
}
