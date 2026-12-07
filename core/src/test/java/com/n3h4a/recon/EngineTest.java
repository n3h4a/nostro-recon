package com.n3h4a.recon;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.n3h4a.recon.engine.Break;
import com.n3h4a.recon.engine.BreakType;
import com.n3h4a.recon.engine.Match;
import com.n3h4a.recon.engine.MatchRule;
import com.n3h4a.recon.engine.ReconConfig;
import com.n3h4a.recon.engine.ReconResult;
import com.n3h4a.recon.engine.Reconciler;
import com.n3h4a.recon.engine.Severity;
import com.n3h4a.recon.generate.Evaluation;
import com.n3h4a.recon.generate.ScenarioGenerator;
import com.n3h4a.recon.generate.Writers;
import com.n3h4a.recon.model.Day;
import com.n3h4a.recon.model.LedgerEntry;
import com.n3h4a.recon.model.Side;
import com.n3h4a.recon.model.Statement;
import com.n3h4a.recon.model.StatementEntry;
import com.n3h4a.recon.parse.Camt053Parser;
import com.n3h4a.recon.parse.LedgerCsvParser;
import com.n3h4a.recon.parse.Mt940Parser;

class EngineTest {

    static final Day FRI = Day.of(2026, 12, 4);

    /** A tiny builder: statement entries are written as the correspondent shows them. */
    static final class Book {
        final List<StatementEntry> st = new ArrayList<>();
        final List<LedgerEntry> led = new ArrayList<>();

        Book in(String id, long amount, String ref, String party, Day value) {
            st.add(new StatementEntry(id, amount, "EUR", Side.CREDIT, value, value, ref, id, party, "", "RCDT/ESCT"));
            return this;
        }

        Book out(String id, long amount, String ref, String party, Day value) {
            st.add(new StatementEntry(id, amount, "EUR", Side.DEBIT, value, value, ref, id, party, "", "ICDT/ESCT"));
            return this;
        }

        Book charge(String id, long amount, Day value) {
            st.add(new StatementEntry(id, amount, "EUR", Side.DEBIT, value, value, "", id, "", "Maintenance charges",
                    "MDOP/CHRG"));
            return this;
        }

        /** Our booking for money we expect to receive (debit the nostro). */
        Book expectIn(String id, long amount, String ref, String party, Day value) {
            led.add(new LedgerEntry(id, amount, "EUR", Side.DEBIT, value, ref, party, ""));
            return this;
        }

        /** Our booking for money we sent (credit the nostro). */
        Book sent(String id, long amount, String ref, String party, Day value) {
            led.add(new LedgerEntry(id, amount, "EUR", Side.CREDIT, value, ref, party, ""));
            return this;
        }

        ReconResult run() {
            long movement = 0;
            for (StatementEntry e : st) {
                movement += e.signed();
            }
            Statement s = new Statement("S1", "DE89", "EUR", 1_000_000, FRI.plusDays(-1), 1_000_000 + movement, FRI, st);
            return Reconciler.run(s, led, ReconConfig.defaults());
        }
    }

    static Match only(ReconResult r) {
        assertThat(r.matches).hasSize(1);
        return r.matches.get(0);
    }

    static List<BreakType> breakTypes(ReconResult r) {
        return r.breaks.stream().map(b -> b.type).toList();
    }

    @Nested
    class Rules {

        @Test
        void exactReferenceUsesTheMirror() {
            // statement CREDIT pairs with ledger DEBIT; a ledger CREDIT of the same amount is a different movement
            ReconResult r = new Book()
                    .in("S1", 1_500_000, "INV-2026-0042", "Muller", FRI)
                    .sent("L0", 1_500_000, "INV-2026-0042", "Muller", FRI)
                    .expectIn("L1", 1_500_000, "INV-2026-0042", "Muller", FRI)
                    .run();
            Match m = r.matches.get(0);
            assertThat(m.rule).isEqualTo(MatchRule.EXACT_REFERENCE);
            assertThat(m.ledgerIds).containsExactly("L1");
            assertThat(m.confidence).isEqualTo(100);
        }

        @Test
        void referenceFormattingDoesNotMatter() {
            ReconResult r = new Book()
                    .in("S1", 10_000, "inv/2026/0042", "", FRI)
                    .expectIn("L1", 10_000, "INV-2026-0042", "", FRI.plusBusinessDays(-2))
                    .run();
            assertThat(only(r).rule).isEqualTo(MatchRule.EXACT_REFERENCE);
            assertThat(only(r).confidence).isEqualTo(97);
        }

        @Test
        void typoInReference() {
            ReconResult r = new Book()
                    .in("S1", 10_000, "INV-2026-0O42", "Acme", FRI)
                    .expectIn("L1", 10_000, "INV-2026-0042", "Acme", FRI)
                    .run();
            assertThat(only(r).rule).isEqualTo(MatchRule.FUZZY_REFERENCE);
            assertThat(r.breaks).isEmpty();
        }

        @Test
        void chargesDeductedLeavesASmallBreak() {
            ReconResult r = new Book()
                    .in("S1", 997_500, "INV-7", "Acme", FRI)       // 9,975.00 arrived
                    .expectIn("L1", 1_000_000, "INV-7", "Acme", FRI) // 10,000.00 expected
                    .out("S2", 502_500, "PAY-8", "Bolt", FRI)       // 5,025.00 debited
                    .sent("L2", 500_000, "PAY-8", "Bolt", FRI)       // 5,000.00 sent
                    .run();
            assertThat(r.matches).extracting(m -> m.rule).containsOnly(MatchRule.CHARGES_DEDUCTED);
            assertThat(r.breaks).extracting(b -> b.type).containsOnly(BreakType.CHARGES_DIFFERENCE);
            assertThat(r.breaks).extracting(b -> b.amount).containsExactly(-2_500L, -2_500L);
            assertThat(r.breaks).extracting(b -> b.severity).containsOnly(Severity.LOW);
            assertThat(r.differenceExplained()).isTrue();
        }

        @Test
        void missingReferenceMatchesOnAmountAndDate() {
            ReconResult r = new Book()
                    .in("S1", 123_456, "", "Acme", FRI)
                    .expectIn("L1", 123_456, "INV-9", "Acme", FRI.plusBusinessDays(-1))
                    .run();
            assertThat(only(r).rule).isEqualTo(MatchRule.AMOUNT_AND_DATE);
        }

        @Test
        void equalAmountsWithDifferentReferencesAreNotEvidence() {
            ReconResult r = new Book()
                    .in("S1", 100_000, "PAY-2026-00389", "Helvetia", FRI)
                    .expectIn("L1", 100_000, "PAY-2026-00723", "Bianchi", FRI)
                    .run();
            assertThat(r.matches).isEmpty();
            assertThat(breakTypes(r)).containsExactlyInAnyOrder(BreakType.UNIDENTIFIED_RECEIPT, BreakType.IN_TRANSIT);
        }

        @Test
        void bulkSettlementBothWays() {
            ReconResult r = new Book()
                    .in("S1", 600_000, "BLK7005W9", "Atlas", FRI)
                    .expectIn("L1", 100_000, "BLK7005W9/1", "Atlas", FRI)
                    .expectIn("L2", 200_000, "BLK7005W9/2", "Atlas", FRI)
                    .expectIn("L3", 300_000, "BLK7005W9/3", "Atlas", FRI)
                    .in("S2", 40_000, "INV-55", "Celtic", FRI)
                    .in("S3", 60_000, "INV-55", "Celtic", FRI)
                    .expectIn("L4", 100_000, "INV-55", "Celtic", FRI)
                    .run();
            assertThat(r.matches).extracting(m -> m.rule).containsOnly(MatchRule.SPLIT_SETTLEMENT);
            assertThat(r.matches.get(0).ledgerIds).containsExactlyInAnyOrder("L1", "L2", "L3");
            assertThat(r.matches.get(1).statementIds).containsExactlyInAnyOrder("S2", "S3");
            assertThat(r.breaks).isEmpty();
        }

        @Test
        void identicalCandidatesAreLeftForAPerson() {
            ReconResult r = new Book()
                    .in("S1", 1_000_077, "", "Fjord", FRI)
                    .in("S2", 1_000_077, "", "Fjord", FRI)
                    .expectIn("L1", 1_000_077, "PO45001", "Fjord", FRI)
                    .expectIn("L2", 1_000_077, "PO45002", "Fjord", FRI)
                    .run();
            assertThat(r.matches).isEmpty();
            assertThat(breakTypes(r)).containsOnly(BreakType.AMBIGUOUS);
            Break b = r.breaks.get(0);
            assertThat(b.candidates).containsExactlyInAnyOrder("L1", "L2");
        }
    }

    @Nested
    class Breaks {

        @Test
        void everyKindOfOpenItem() {
            ReconResult r = new Book()
                    .in("S1", 50_000, "INV-1", "A", FRI).expectIn("L1", 50_000, "INV-1", "A", FRI)
                    .in("S2", 50_000, "INV-1", "A", FRI)                         // duplicate on statement
                    .charge("S3", 4_500, FRI)                                       // bank charge
                    .in("S4", 77_700, "UNKNOWN-1", "Stranger", FRI)                // unidentified receipt
                    .out("S5", 88_800, "X-9", "Somebody", FRI)                     // unexpected debit
                    .sent("L2", 66_600, "PAY-3", "B", FRI.plusBusinessDays(-8))     // missing on statement, aged
                    .expectIn("L3", 55_500, "INV-4", "C", FRI)                      // in transit
                    .sent("L4", 30_000, "PAY-5", "D", FRI).out("S6", 30_000, "PAY-5", "D", FRI)
                    .sent("L5", 30_000, "PAY-5", "D", FRI)                          // duplicate booking
                    .run();
            assertThat(breakTypes(r)).containsExactlyInAnyOrder(BreakType.DUPLICATE_ON_STATEMENT,
                    BreakType.UNBOOKED_CHARGE, BreakType.UNIDENTIFIED_RECEIPT, BreakType.UNEXPECTED_DEBIT,
                    BreakType.MISSING_ON_STATEMENT, BreakType.IN_TRANSIT, BreakType.DUPLICATE_IN_LEDGER);
            Break missing = r.breaks.stream().filter(b -> b.type == BreakType.MISSING_ON_STATEMENT).findFirst().get();
            assertThat(missing.ageDays).isEqualTo(8);
            assertThat(missing.agingBucket).isEqualTo("6-10 days");
            assertThat(missing.severity).isEqualTo(Severity.HIGH);
            assertThat(missing.amount).isEqualTo(66_600L); // our payment not debited: statement is 666.00 better off
            Break dup = r.breaks.stream().filter(b -> b.type == BreakType.DUPLICATE_ON_STATEMENT).findFirst().get();
            assertThat(dup.severity).isEqualTo(Severity.HIGH);
            assertThat(dup.candidates).containsExactly("S1");
            for (Break b : r.breaks) {
                assertThat(b.type.owner).isNotBlank();
                assertThat(b.type.action).isNotBlank();
                assertThat(b.reason).isNotBlank();
            }
        }

        @Test
        void bankChargeNeverMatchesACustomerPaymentOfTheSameAmount() {
            ReconResult r = new Book()
                    .charge("S1", 4_000, FRI)
                    .sent("L1", 4_000, "PAY-77", "Supplier", FRI)
                    .run();
            assertThat(r.matches).isEmpty();
        }
    }

    @Nested
    class Controls {

        @Test
        void differenceIsAlwaysFullyExplained() {
            for (long seed = 1; seed <= 25; seed++) {
                ScenarioGenerator.Scenario sc = ScenarioGenerator.generate(seed, 400, FRI, "EUR");
                ReconResult r = Reconciler.run(sc.statement, sc.ledger, ReconConfig.defaults());
                assertThat(r.statementIntegrityOk()).isTrue();
                assertThat(r.differenceExplained()).as("seed " + seed).isTrue();
                assertThat(r.statementEntriesMatched() + r.breaks.stream()
                        .filter(b -> b.type != BreakType.CHARGES_DIFFERENCE)
                        .mapToInt(b -> b.statementIds.size()).sum()).isEqualTo(sc.statement.entries.size());
            }
        }

        @Test
        void statementThatDoesNotAddUpIsReported() {
            List<StatementEntry> entries = List.of(new StatementEntry("S1", 100, "EUR", Side.CREDIT, FRI, FRI, "R",
                    "S1", "", "", ""));
            Statement broken = new Statement("S", "A", "EUR", 1_000, FRI, 5_000, FRI, entries);
            ReconResult r = Reconciler.run(broken, List.of(), ReconConfig.defaults());
            assertThat(r.statementIntegrityOk()).isFalse();
            assertThat(broken.integrityDifference()).isEqualTo(-3_900L);
        }

        @Test
        void otherCurrencyLedgerRowsAreLeftOut() {
            List<LedgerEntry> ledger = List.of(new LedgerEntry("L1", 100, "USD", Side.DEBIT, FRI, "R", "", ""));
            Statement s = new Statement("S", "A", "EUR", 0, FRI, 0, FRI, List.of());
            ReconResult r = Reconciler.run(s, ledger, ReconConfig.defaults());
            assertThat(r.ledgerOtherCurrency).isEqualTo(1);
            assertThat(r.breaks).isEmpty();
        }
    }

    @Nested
    class Files {

        @Test
        void generatedFilesReadBackIdentically() {
            ScenarioGenerator.Scenario sc = ScenarioGenerator.generate(42, 300, FRI, "EUR");
            Statement camt = Camt053Parser.parse(Writers.camt053(sc.statement)).get(0);
            Statement mt = Mt940Parser.parse(Writers.mt940(sc.statement)).get(0);
            List<LedgerEntry> ledger = LedgerCsvParser.parse(Writers.ledgerCsv(sc.ledger));
            for (Statement back : List.of(camt, mt)) {
                assertThat(back.entries).hasSameSizeAs(sc.statement.entries);
                assertThat(back.openingBalance).isEqualTo(sc.statement.openingBalance);
                assertThat(back.closingBalance).isEqualTo(sc.statement.closingBalance);
                assertThat(back.integrityDifference()).isZero();
                for (int i = 0; i < back.entries.size(); i++) {
                    StatementEntry a = sc.statement.entries.get(i);
                    StatementEntry b = back.entries.get(i);
                    assertThat(b.amount).isEqualTo(a.amount);
                    assertThat(b.side).isEqualTo(a.side);
                    assertThat(b.valueDate).isEqualTo(a.valueDate);
                    assertThat(b.reference).isEqualTo(a.reference);
                }
            }
            assertThat(ledger).hasSameSizeAs(sc.ledger);
            // reconciling the parsed files gives the same answer as reconciling the objects
            ReconResult direct = Reconciler.run(sc.statement, sc.ledger, ReconConfig.defaults());
            ReconResult viaFiles = Reconciler.run(camt, ledger, ReconConfig.defaults());
            assertThat(viaFiles.matches).hasSameSizeAs(direct.matches);
            assertThat(viaFiles.breaks).hasSameSizeAs(direct.breaks);
        }
    }

    /**
     * The accuracy gate. Seeds 900001-900030 are never looked at while tuning; if a change makes the engine pair the
     * wrong entries, this fails the build.
     */
    @Test
    void accuracyOnHeldOutScenarios() {
        int found = 0;
        int correct = 0;
        int expected = 0;
        int breakItems = 0;
        int classified = 0;
        for (long seed = 900_001; seed <= 900_030; seed++) {
            ScenarioGenerator.Scenario sc = ScenarioGenerator.generate(seed, 1_000, FRI, "EUR");
            ReconResult r = Reconciler.run(sc.statement, sc.ledger, ReconConfig.defaults());
            Evaluation e = Evaluation.of(sc, r);
            found += e.foundGroups;
            correct += e.correctGroups;
            expected += e.expectedGroups;
            breakItems += e.expectedBreakItems;
            classified += e.correctlyClassified;
        }
        assertThat((double) correct / found).as("match precision").isGreaterThanOrEqualTo(0.999);
        assertThat((double) correct / expected).as("match recall").isGreaterThanOrEqualTo(0.995);
        assertThat((double) classified / breakItems).as("break accuracy").isGreaterThanOrEqualTo(0.99);
    }
}
