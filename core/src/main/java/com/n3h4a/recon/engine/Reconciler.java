package com.n3h4a.recon.engine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.n3h4a.recon.model.Day;
import com.n3h4a.recon.model.LedgerEntry;
import com.n3h4a.recon.model.Money;
import com.n3h4a.recon.model.Side;
import com.n3h4a.recon.model.Statement;
import com.n3h4a.recon.model.StatementEntry;

/**
 * Matches a correspondent's statement against our ledger in passes, strictest first, then classifies whatever is
 * left into breaks a team can act on.
 *
 * <ol>
 *   <li><b>Exact reference</b>: same reference, amount and direction within the date window.</li>
 *   <li><b>Fuzzy reference</b>: same amount and direction; references differ by a typo.</li>
 *   <li><b>Charges deducted</b>: same reference; the correspondent's amount is lower by bank charges.</li>
 *   <li><b>Amount and date</b>: one side has no usable reference; same amount within the window, with
 *       tie-breaks, and never when the references contradict each other.</li>
 *   <li><b>Split settlement</b>: one entry equals several related entries on the other side.</li>
 *   <li><b>Duplicates</b>, then <b>classification</b> of the rest.</li>
 * </ol>
 *
 * Every pass is deterministic, and every match records the rule and evidence, so the result can be audited.
 */
public final class Reconciler {

    private final Statement statement;
    private final ReconConfig cfg;
    private final List<StatementEntry> s;
    private final List<LedgerEntry> l;
    private final String[] sRef;
    private final String[] lRef;
    private final String[] sParty;
    private final String[] lParty;
    private final boolean[] sDone;
    private final boolean[] lDone;
    /** Statement-perspective side of each ledger entry (ledger DEBIT = statement CREDIT). */
    private final Side[] lSide;
    private final List<Match> matches = new ArrayList<>();
    private final List<Break> breaks = new ArrayList<>();
    private final Map<Integer, List<Integer>> ambiguousStatement = new HashMap<>();
    private final Map<Integer, List<Integer>> ambiguousLedger = new HashMap<>();
    /** Partner statement index of each matched statement entry's ledger set, for duplicate detection. */
    private final int otherCurrency;

    private Reconciler(Statement statement, List<LedgerEntry> ledger, ReconConfig cfg) {
        this.statement = statement;
        this.cfg = cfg;
        this.s = new ArrayList<>(statement.entries);
        this.l = new ArrayList<>();
        int skipped = 0;
        for (LedgerEntry e : ledger) {
            if (statement.currency.isEmpty() || e.currency.equalsIgnoreCase(statement.currency)) {
                l.add(e);
            } else {
                skipped++;
            }
        }
        this.otherCurrency = skipped;
        sRef = new String[s.size()];
        lRef = new String[l.size()];
        sParty = new String[s.size()];
        lParty = new String[l.size()];
        lSide = new Side[l.size()];
        for (int i = 0; i < s.size(); i++) {
            sRef[i] = Similarity.normalise(s.get(i).reference);
            sParty[i] = Similarity.normalise(s.get(i).counterparty);
        }
        for (int j = 0; j < l.size(); j++) {
            lRef[j] = Similarity.normalise(l.get(j).reference);
            lParty[j] = Similarity.normalise(l.get(j).counterparty);
            lSide[j] = l.get(j).side.mirror();
        }
        sDone = new boolean[s.size()];
        lDone = new boolean[l.size()];
    }

    public static ReconResult run(Statement statement, List<LedgerEntry> ledger, ReconConfig cfg) {
        Reconciler r = new Reconciler(statement, ledger, cfg);
        r.exactReference();
        r.fuzzyReference();
        r.chargesDeducted();
        r.amountAndDate();
        r.splitSettlement();
        r.classify();
        return new ReconResult(statement, cfg, r.matches, r.breaks, r.l.size(), r.otherCurrency,
                r.statementMovement(), r.ledgerMovement());
    }

    // ---------------------------------------------------------------------------------------------
    // Passes

    private void exactReference() {
        Map<String, List<Integer>> byKey = new HashMap<>();
        for (int j = 0; j < l.size(); j++) {
            if (!lRef[j].isEmpty()) {
                byKey.computeIfAbsent(lRef[j] + "|" + l.get(j).amount + "|" + lSide[j], k -> new ArrayList<>()).add(j);
            }
        }
        for (int i = 0; i < s.size(); i++) {
            if (sRef[i].isEmpty()) {
                continue;
            }
            List<Integer> cands = byKey.get(sRef[i] + "|" + s.get(i).amount + "|" + s.get(i).side);
            int best = closestOpen(i, cands);
            if (best >= 0) {
                int days = Math.abs(gap(i, best));
                match(MatchRule.EXACT_REFERENCE, days == 0 ? 100 : 97, i, best, 0,
                        "Reference " + s.get(i).reference + ", amount and direction agree"
                                + (days == 0 ? "." : "; value dates " + days + " business day(s) apart."));
            }
        }
    }

    private void fuzzyReference() {
        Map<String, List<Integer>> byAmount = amountIndex();
        for (int i = 0; i < s.size(); i++) {
            if (sDone[i] || sRef[i].isEmpty()) {
                continue;
            }
            List<Integer> cands = byAmount.get(s.get(i).amount + "|" + s.get(i).side);
            if (cands == null) {
                continue;
            }
            int best = -1;
            double bestSim = 0;
            boolean tie = false;
            for (int j : cands) {
                if (lDone[j] || lRef[j].isEmpty() || !inWindow(i, j) || partiesContradict(i, j)) {
                    continue;
                }
                double sim = Similarity.of(sRef[i], lRef[j]);
                if (sim < cfg.fuzzyThreshold) {
                    continue;
                }
                if (sim > bestSim) {
                    best = j;
                    bestSim = sim;
                    tie = false;
                } else if (sim == bestSim) {
                    tie = true;
                }
            }
            if (best >= 0 && !tie) {
                match(MatchRule.FUZZY_REFERENCE, 80 + (int) Math.round(15 * bestSim), i, best, 0,
                        "Amount and direction agree; reference '" + s.get(i).reference + "' on the statement vs '"
                                + l.get(best).reference + "' in the ledger (" + pct(bestSim) + " similar).");
            }
        }
    }

    /**
     * Correspondents often take their fee out of the payment: an incoming 10,000.00 arrives as 9,975.00, and an
     * outgoing payment is debited with the fee on top. Either way the statement is less favourable to us than the
     * ledger, by no more than the agreed tolerance.
     */
    private void chargesDeducted() {
        Map<String, List<Integer>> byRef = new HashMap<>();
        for (int j = 0; j < l.size(); j++) {
            if (!lDone[j] && !lRef[j].isEmpty()) {
                byRef.computeIfAbsent(lRef[j], k -> new ArrayList<>()).add(j);
            }
        }
        Map<String, Integer> openRefs = new HashMap<>();
        for (int k = 0; k < s.size(); k++) {
            if (!sDone[k] && !sRef[k].isEmpty()) {
                openRefs.merge(sRef[k], 1, Integer::sum);
            }
        }
        for (int i = 0; i < s.size(); i++) {
            if (sDone[i] || sRef[i].isEmpty()) {
                continue;
            }
            // Several open entries with this reference are a payment received in parts: an exact sum (the
            // split pass) explains them better than an approximate charge.
            if (openRefs.getOrDefault(sRef[i], 0) > 1) {
                continue;
            }
            int best = -1;
            long bestDiff = 0;
            List<Integer> sameRef = byRef.get(sRef[i]);
            if (sameRef == null) {
                continue;
            }
            for (int j : sameRef) {
                if (lDone[j] || lSide[j] != s.get(i).side || !inWindow(i, j)) {
                    continue;
                }
                long diff = s.get(i).signed() - l.get(j).signedAsStatement();
                if (diff >= 0 || -diff > cfg.chargeTolerance) {
                    continue;
                }
                // A charge is taken off the same payment, so the reference must be the same one, not just a
                // similar one: sequential invoice numbers (INV-00142, INV-00143) are 93% similar.
                if (!sRef[i].equals(lRef[j])) {
                    continue;
                }
                if (best < 0 || -diff < -bestDiff) {
                    best = j;
                    bestDiff = diff;
                }
            }
            if (best >= 0) {
                String ccy = s.get(i).currency;
                Match m = match(MatchRule.CHARGES_DEDUCTED, 90, i, best, bestDiff,
                        "Reference matches; the statement shows " + Money.display(-bestDiff, ccy) + " " + ccy
                                + " less than booked, consistent with bank charges.");
                addBreak(BreakType.CHARGES_DIFFERENCE, List.of(i), List.of(best), bestDiff, s.get(i).valueDate,
                        "Payment " + s.get(i).reference + " matched (" + m.id + "), but "
                                + Money.display(-bestDiff, ccy) + " " + ccy + " was deducted, most likely as charges.",
                        List.of(), s.get(i).reference, s.get(i).counterparty);
            }
        }
    }

    /**
     * For entries without a usable reference: the same amount and direction within the date window. Entries with
     * the fewest candidates are settled first, and a pair is never made when both sides carry references that
     * clearly disagree, because then the amount is a coincidence, not evidence.
     */
    private void amountAndDate() {
        Map<String, List<Integer>> byAmount = amountIndex();
        List<Integer> order = new ArrayList<>();
        Map<Integer, Integer> candidateCount = new HashMap<>();
        for (int i = 0; i < s.size(); i++) {
            if (!sDone[i]) {
                order.add(i);
                candidateCount.put(i, candidates(i, byAmount).size());
            }
        }
        order.sort((a, b) -> {
            int c = Integer.compare(candidateCount.get(a), candidateCount.get(b));
            return c != 0 ? c : Integer.compare(a, b);
        });
        for (int i : order) {
            List<Integer> cands = candidates(i, byAmount);
            if (cands.isEmpty()) {
                continue;
            }
            int chosen = -1;
            int confidence = 0;
            String why = "";
            if (cands.size() == 1) {
                chosen = cands.get(0);
                boolean sameDay = gap(i, chosen) == 0;
                boolean sameParty = sameParty(i, chosen);
                confidence = sameDay && sameParty ? 90 : sameDay || sameParty ? 85 : 80;
                why = "The only open entry with this amount and direction within " + cfg.dateWindowDays
                        + " business days" + (sameParty ? ", same counterparty" : "") + ".";
            } else {
                double bestScore = 0;
                boolean tie = false;
                for (int j : cands) {
                    double score = (sameParty(i, j) ? 2 : 0) + (gap(i, j) == 0 ? 0.5 : 0);
                    double sim = Similarity.of(sRef[i], lRef[j]);
                    if (sim >= 0.5) {
                        score += sim;
                    }
                    if (score > bestScore) {
                        bestScore = score;
                        chosen = j;
                        tie = false;
                    } else if (score == bestScore) {
                        tie = true;
                    }
                }
                if (tie || bestScore == 0) {
                    ambiguousStatement.put(i, cands);
                    for (int j : cands) {
                        ambiguousLedger.computeIfAbsent(j, k -> new ArrayList<>()).add(i);
                    }
                    continue;
                }
                confidence = 75;
                why = cands.size() + " open entries have this amount; chosen on counterparty, value date and reference.";
            }
            match(MatchRule.AMOUNT_AND_DATE, confidence, i, chosen, 0, why);
        }
        // An ambiguity that a later match resolved is no longer ambiguous.
        ambiguousStatement.keySet().removeIf(i -> sDone[i]);
    }

    private List<Integer> candidates(int i, Map<String, List<Integer>> byAmount) {
        List<Integer> out = new ArrayList<>();
        List<Integer> all = byAmount.get(s.get(i).amount + "|" + s.get(i).side);
        if (all == null) {
            return out;
        }
        boolean bankInitiated = isCharge(s.get(i)) || isInterest(s.get(i));
        for (int j : all) {
            if (!lDone[j] && inWindow(i, j) && !referencesContradict(i, j)
                    && (!bankInitiated || looksLikeFeeOrInterest(l.get(j)))) {
                out.add(j);
            }
        }
        return out;
    }

    /**
     * The amount-and-date pass is for entries without a usable reference. When both sides do carry references and
     * they are not the same (allowing for a typo), or the counterparties are clearly different people, an equal
     * amount is a coincidence, not evidence.
     */
    private boolean referencesContradict(int i, int j) {
        boolean refsDisagree = !sRef[i].isEmpty() && !lRef[j].isEmpty()
                && Similarity.of(sRef[i], lRef[j]) < cfg.fuzzyThreshold;
        return refsDisagree || partiesContradict(i, j);
    }

    /** Both counterparties are known and share little: "Muller & Sohn GmbH" vs "Muller und Sohn GmbH" is fine. */
    private boolean partiesContradict(int i, int j) {
        return !sParty[i].isEmpty() && !lParty[j].isEmpty() && !sParty[i].equals(lParty[j])
                && Similarity.of(sParty[i], lParty[j]) < 0.5;
    }

    /**
     * Bulk settlements: the correspondent books one entry for several of our payments (or the reverse). Only
     * related entries are combined (same counterparty, or references that share a root), so that unrelated
     * amounts never add up to a match by coincidence.
     */
    private void splitSettlement() {
        // Ledger entries by reference root (first 6 characters) and by counterparty, so each statement entry looks
        // only at entries that could plausibly belong to it.
        Map<String, List<Integer>> lByRoot = new HashMap<>();
        Map<String, List<Integer>> lByParty = new HashMap<>();
        for (int j = 0; j < l.size(); j++) {
            if (lDone[j]) {
                continue;
            }
            if (lRef[j].length() >= 6) {
                lByRoot.computeIfAbsent(lRef[j].substring(0, 6), k -> new ArrayList<>()).add(j);
            }
            if (!lParty[j].isEmpty()) {
                lByParty.computeIfAbsent(lParty[j], k -> new ArrayList<>()).add(j);
            }
        }
        for (int i = 0; i < s.size(); i++) {
            if (sDone[i]) {
                continue;
            }
            List<Integer> parts = null;
            boolean byReference = false;
            if (sRef[i].length() >= 6) {
                List<Integer> pool = new ArrayList<>();
                for (int j : lByRoot.getOrDefault(sRef[i].substring(0, 6), List.of())) {
                    if (!lDone[j] && lSide[j] == s.get(i).side && l.get(j).amount < s.get(i).amount && inWindow(i, j)
                            && refFamily(sRef[i], lRef[j])) {
                        pool.add(j);
                    }
                }
                parts = uniqueSubset(pool, s.get(i).amount, true);
                byReference = parts != null;
            }
            if (parts == null && !sParty[i].isEmpty()) {
                List<Integer> pool = new ArrayList<>();
                for (int j : lByParty.getOrDefault(sParty[i], List.of())) {
                    if (!lDone[j] && lSide[j] == s.get(i).side && l.get(j).amount < s.get(i).amount && inWindow(i, j)) {
                        pool.add(j);
                    }
                }
                // Many open entries for one counterparty make a coincidental sum likely: do not guess.
                if (pool.size() <= SMALL_POOL) {
                    parts = uniqueSubset(pool, s.get(i).amount, true);
                }
            }
            if (parts != null) {
                List<String> ids = new ArrayList<>();
                for (int j : parts) {
                    lDone[j] = true;
                    ids.add(l.get(j).id);
                }
                sDone[i] = true;
                matches.add(new Match(nextMatchId(), MatchRule.SPLIT_SETTLEMENT, byReference ? 90 : 80,
                        List.of(s.get(i).id), ids, 0, "One statement entry settles " + parts.size()
                        + " ledger entries " + (byReference ? "of the same reference family." : "of the same counterparty.")));
            }
        }

        Map<String, List<Integer>> sByRoot = new HashMap<>();
        Map<String, List<Integer>> sByParty = new HashMap<>();
        for (int i = 0; i < s.size(); i++) {
            if (sDone[i]) {
                continue;
            }
            if (sRef[i].length() >= 6) {
                sByRoot.computeIfAbsent(sRef[i].substring(0, 6), k -> new ArrayList<>()).add(i);
            }
            if (!sParty[i].isEmpty()) {
                sByParty.computeIfAbsent(sParty[i], k -> new ArrayList<>()).add(i);
            }
        }
        for (int j = 0; j < l.size(); j++) {
            if (lDone[j]) {
                continue;
            }
            List<Integer> parts = null;
            boolean byReference = false;
            if (lRef[j].length() >= 6) {
                List<Integer> pool = new ArrayList<>();
                for (int i : sByRoot.getOrDefault(lRef[j].substring(0, 6), List.of())) {
                    if (!sDone[i] && s.get(i).side == lSide[j] && s.get(i).amount < l.get(j).amount && inWindow(i, j)
                            && refFamily(lRef[j], sRef[i])) {
                        pool.add(i);
                    }
                }
                parts = uniqueSubset(pool, l.get(j).amount, false);
                byReference = parts != null;
            }
            if (parts == null && !lParty[j].isEmpty()) {
                List<Integer> pool = new ArrayList<>();
                for (int i : sByParty.getOrDefault(lParty[j], List.of())) {
                    if (!sDone[i] && s.get(i).side == lSide[j] && s.get(i).amount < l.get(j).amount && inWindow(i, j)) {
                        pool.add(i);
                    }
                }
                if (pool.size() <= SMALL_POOL) {
                    parts = uniqueSubset(pool, l.get(j).amount, false);
                }
            }
            if (parts != null) {
                List<String> ids = new ArrayList<>();
                for (int i : parts) {
                    sDone[i] = true;
                    ids.add(s.get(i).id);
                }
                lDone[j] = true;
                matches.add(new Match(nextMatchId(), MatchRule.SPLIT_SETTLEMENT, byReference ? 90 : 80, ids,
                        List.of(l.get(j).id), 0, parts.size() + " statement entries settle one ledger entry "
                        + (byReference ? "of the same reference family." : "of the same counterparty.")));
            }
        }
    }

    /** Largest counterparty pool searched for a split when no reference ties the entries together. */
    private static final int SMALL_POOL = 12;

    /** "BLK7005W9" and "BLK7005W9/2" belong together: one reference is the other plus a suffix. */
    private static boolean refFamily(String whole, String part) {
        return part.length() > whole.length() ? part.startsWith(whole) : whole.equals(part);
    }

    /** The one subset of 2..maxSplit entries summing exactly to {@code target}; null if none or more than one. */
    private List<Integer> uniqueSubset(List<Integer> pool, long target, boolean poolIsLedger) {
        if (pool.size() < 2) {
            return null;
        }
        List<Integer> sorted = new ArrayList<>(pool);
        sorted.sort((a, b) -> Long.compare(amountOf(b, poolIsLedger), amountOf(a, poolIsLedger)));
        if (sorted.size() > 16) {
            sorted = sorted.subList(0, 16);
        }
        List<List<Integer>> found = new ArrayList<>();
        search(sorted, 0, target, new ArrayList<>(), found, poolIsLedger);
        return found.size() == 1 ? found.get(0) : null;
    }

    private void search(List<Integer> pool, int from, long remaining, List<Integer> chosen,
                        List<List<Integer>> found, boolean ledger) {
        if (found.size() > 1) {
            return;
        }
        if (remaining == 0 && chosen.size() >= 2) {
            found.add(new ArrayList<>(chosen));
            return;
        }
        if (chosen.size() == cfg.maxSplit || remaining <= 0) {
            return;
        }
        for (int k = from; k < pool.size(); k++) {
            long a = amountOf(pool.get(k), ledger);
            if (a > remaining) {
                continue;
            }
            chosen.add(pool.get(k));
            search(pool, k + 1, remaining - a, chosen, found, ledger);
            chosen.remove(chosen.size() - 1);
        }
    }

    private long amountOf(int idx, boolean ledger) {
        return ledger ? l.get(idx).amount : s.get(idx).amount;
    }

    // ---------------------------------------------------------------------------------------------
    // What is left

    private void classify() {
        Day asOf = statement.closingDate;
        // Duplicates: an open entry identical to one that is already matched.
        for (int i = 0; i < s.size(); i++) {
            if (sDone[i]) {
                continue;
            }
            int twin = matchedTwinOnStatement(i);
            if (twin >= 0) {
                sDone[i] = true;
                addBreak(BreakType.DUPLICATE_ON_STATEMENT, List.of(i), List.of(), s.get(i).signed(), s.get(i).valueDate,
                        "Same " + (sRef[i].isEmpty() ? "amount, counterparty and value date" : "reference and amount")
                                + " as " + s.get(twin).id + ", which is already matched.",
                        List.of(s.get(twin).id), s.get(i).reference, s.get(i).counterparty);
            }
        }
        for (int j = 0; j < l.size(); j++) {
            if (lDone[j]) {
                continue;
            }
            int twin = matchedTwinInLedger(j);
            if (twin >= 0) {
                lDone[j] = true;
                addBreak(BreakType.DUPLICATE_IN_LEDGER, List.of(), List.of(j), -l.get(j).signedAsStatement(),
                        l.get(j).valueDate,
                        "Same reference and amount as " + l.get(twin).id + ", which is already matched.",
                        List.of(l.get(twin).id), l.get(j).reference, l.get(j).counterparty);
            }
        }

        for (int i = 0; i < s.size(); i++) {
            if (sDone[i]) {
                continue;
            }
            StatementEntry e = s.get(i);
            List<String> cands = new ArrayList<>();
            BreakType type;
            String reason;
            if (ambiguousStatement.containsKey(i)) {
                for (int j : ambiguousStatement.get(i)) {
                    cands.add(l.get(j).id);
                }
                type = BreakType.AMBIGUOUS;
                reason = cands.size() + " ledger entries have the same amount and date and nothing tells them apart.";
            } else if (isCharge(e)) {
                type = BreakType.UNBOOKED_CHARGE;
                reason = "Charge debited by the correspondent" + (e.narrative.isEmpty() ? "" : ": " + e.narrative) + ".";
            } else if (isInterest(e)) {
                type = BreakType.UNBOOKED_INTEREST;
                reason = "Interest " + (e.side == Side.CREDIT ? "credited" : "debited") + " by the correspondent.";
            } else if (e.side == Side.CREDIT) {
                type = BreakType.UNIDENTIFIED_RECEIPT;
                reason = "Received " + Money.display(e.amount, e.currency) + " " + e.currency
                        + (e.counterparty.isEmpty() ? "" : " from " + e.counterparty) + " with no matching booking.";
            } else {
                type = BreakType.UNEXPECTED_DEBIT;
                reason = "Debited " + Money.display(e.amount, e.currency) + " " + e.currency
                        + (e.counterparty.isEmpty() ? "" : " to " + e.counterparty) + " with no matching booking.";
            }
            addBreak(type, List.of(i), List.of(), e.signed(), e.valueDate, reason, cands, e.reference, e.counterparty);
        }

        for (int j = 0; j < l.size(); j++) {
            if (lDone[j]) {
                continue;
            }
            LedgerEntry e = l.get(j);
            List<String> cands = new ArrayList<>();
            BreakType type;
            String reason;
            int age = e.valueDate.businessDaysUntil(asOf);
            if (ambiguousLedger.containsKey(j) && anyOpen(ambiguousLedger.get(j))) {
                for (int i : ambiguousLedger.get(j)) {
                    cands.add(s.get(i).id);
                }
                type = BreakType.AMBIGUOUS;
                reason = "Could be the match for " + String.join(", ", cands) + "; nothing tells the candidates apart.";
            } else if (age <= cfg.timingDays) {
                type = BreakType.IN_TRANSIT;
                reason = age < 0 ? "Value date " + e.valueDate + " is after the statement date."
                        : "Value date " + e.valueDate + " is within " + cfg.timingDays
                        + " business day(s) of the statement date; it may settle on the next statement.";
            } else {
                type = BreakType.MISSING_ON_STATEMENT;
                reason = (e.side == Side.DEBIT ? "Expected receipt" : "Payment") + " of "
                        + Money.display(e.amount, e.currency) + " " + e.currency
                        + (e.counterparty.isEmpty() ? "" : (e.side == Side.DEBIT ? " from " : " to ") + e.counterparty)
                        + " not on the statement " + age + " business days after its value date.";
            }
            addBreak(type, List.of(), List.of(j), -e.signedAsStatement(), e.valueDate, reason, cands, e.reference,
                    e.counterparty);
        }
    }

    private boolean anyOpen(List<Integer> statementIdx) {
        for (int i : statementIdx) {
            if (!sDone[i]) {
                return true;
            }
        }
        return false;
    }

    private int matchedTwinOnStatement(int i) {
        for (int k = 0; k < s.size(); k++) {
            if (k == i || !sDone[k] || s.get(k).amount != s.get(i).amount || s.get(k).side != s.get(i).side) {
                continue;
            }
            if (Math.abs(s.get(k).valueDate.businessDaysUntil(s.get(i).valueDate)) > cfg.dateWindowDays) {
                continue;
            }
            if (!sRef[i].isEmpty() && sRef[i].equals(sRef[k])) {
                return k;
            }
            if (sRef[i].isEmpty() && sRef[k].isEmpty() && !s.get(i).counterparty.isEmpty()
                    && s.get(i).counterparty.equalsIgnoreCase(s.get(k).counterparty)
                    && s.get(i).valueDate.equals(s.get(k).valueDate)) {
                return k;
            }
        }
        return -1;
    }

    private int matchedTwinInLedger(int j) {
        if (lRef[j].isEmpty()) {
            return -1;
        }
        for (int k = 0; k < l.size(); k++) {
            if (k != j && lDone[k] && l.get(k).amount == l.get(j).amount && lSide[k] == lSide[j]
                    && lRef[k].equals(lRef[j])) {
                return k;
            }
        }
        return -1;
    }

    private static boolean isCharge(StatementEntry e) {
        String code = e.typeCode.toUpperCase(Locale.ROOT);
        String text = e.narrative.toLowerCase(Locale.ROOT);
        return e.side == Side.DEBIT && (code.contains("CHRG") || code.contains("CHG") || code.contains("FEES")
                || text.contains("charge") || text.contains("fee"));
    }

    /**
     * A charge or interest entry is raised by the correspondent itself, so it can only correspond to a booking of
     * the same kind on our side, never to a customer payment that happens to have the same amount.
     */
    private static boolean looksLikeFeeOrInterest(LedgerEntry e) {
        String text = (e.narrative + " " + e.reference).toLowerCase(Locale.ROOT);
        return text.contains("charge") || text.contains("fee") || text.contains("interest");
    }

    private static boolean isInterest(StatementEntry e) {
        String code = e.typeCode.toUpperCase(Locale.ROOT);
        return code.contains("INTR") || code.equals("INT") || code.startsWith("INT ")
                || e.narrative.toLowerCase(Locale.ROOT).contains("interest");
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers

    private Map<String, List<Integer>> amountIndex() {
        Map<String, List<Integer>> byAmount = new HashMap<>();
        for (int j = 0; j < l.size(); j++) {
            byAmount.computeIfAbsent(l.get(j).amount + "|" + lSide[j], k -> new ArrayList<>()).add(j);
        }
        return byAmount;
    }

    private int closestOpen(int i, List<Integer> cands) {
        if (cands == null) {
            return -1;
        }
        int best = -1;
        int bestGap = Integer.MAX_VALUE;
        for (int j : cands) {
            if (lDone[j] || !inWindow(i, j)) {
                continue;
            }
            int g = Math.abs(gap(i, j));
            if (g < bestGap) {
                best = j;
                bestGap = g;
            }
        }
        return best;
    }

    private int gap(int i, int j) {
        return s.get(i).valueDate.businessDaysUntil(l.get(j).valueDate);
    }

    private boolean inWindow(int i, int j) {
        return Math.abs(gap(i, j)) <= cfg.dateWindowDays;
    }

    private boolean sameParty(int i, int j) {
        return !sParty[i].isEmpty() && sParty[i].equals(lParty[j]);
    }

    private Match match(MatchRule rule, int confidence, int i, int j, long difference, String explanation) {
        sDone[i] = true;
        lDone[j] = true;
        Match m = new Match(nextMatchId(), rule, confidence, List.of(s.get(i).id), List.of(l.get(j).id), difference,
                explanation);
        matches.add(m);
        return m;
    }

    private String nextMatchId() {
        return "M" + pad(matches.size() + 1);
    }

    private void addBreak(BreakType type, List<Integer> sIdx, List<Integer> lIdx, long amount, Day valueDate,
                          String reason, List<String> candidates, String reference, String counterparty) {
        List<String> sIds = new ArrayList<>();
        for (int i : sIdx) {
            sIds.add(s.get(i).id);
        }
        List<String> lIds = new ArrayList<>();
        for (int j : lIdx) {
            lIds.add(l.get(j).id);
        }
        int age = valueDate.businessDaysUntil(statement.closingDate);
        // A charges difference is a residual of a matched pair, so it does not count twice in the totals.
        breaks.add(new Break("B" + pad(breaks.size() + 1), type, severity(type, amount, age), sIds,
                type == BreakType.CHARGES_DIFFERENCE ? List.of() : lIds, amount, statement.currency,
                valueDate.toString(), age, reason, candidates, reference, counterparty));
    }

    private Severity severity(BreakType type, long amount, int age) {
        long abs = Math.abs(amount);
        if (type == BreakType.IN_TRANSIT) {
            return Severity.LOW;
        }
        if (type == BreakType.DUPLICATE_ON_STATEMENT || type == BreakType.UNEXPECTED_DEBIT || abs >= cfg.highValue
                || age > cfg.agedDays) {
            return Severity.HIGH;
        }
        if ((type == BreakType.CHARGES_DIFFERENCE || type == BreakType.UNBOOKED_CHARGE
                || type == BreakType.UNBOOKED_INTEREST) && abs <= cfg.chargeTolerance * 10) {
            return Severity.LOW;
        }
        return Severity.MEDIUM;
    }

    private long statementMovement() {
        return statement.movement();
    }

    private long ledgerMovement() {
        long sum = 0;
        for (LedgerEntry e : l) {
            sum += e.signedAsStatement();
        }
        return sum;
    }

    private static String pad(int n) {
        String v = Integer.toString(n);
        return "0000".substring(Math.min(4, v.length())) + v;
    }

    private static String pct(double v) {
        return Math.round(v * 100) + "%";
    }
}
