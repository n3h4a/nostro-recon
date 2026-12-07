package com.n3h4a.recon.generate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.n3h4a.recon.engine.Break;
import com.n3h4a.recon.engine.Match;
import com.n3h4a.recon.engine.ReconResult;

/**
 * Scores a reconciliation against the generator's answer key.
 *
 * <ul>
 *   <li><b>Match precision</b>: of the groups the engine paired, how many are right. A wrong pair is the costly
 *       mistake: it hides two real breaks and marks them as done.</li>
 *   <li><b>Match recall</b>: of the groups that belong together, how many the engine found on its own.</li>
 *   <li><b>Break accuracy</b>: of the items that should stay open, how many got the right break type.</li>
 * </ul>
 */
public final class Evaluation {

    public final int expectedGroups;
    public final int foundGroups;
    public final int correctGroups;
    public final int expectedBreakItems;
    public final int correctlyClassified;
    public final List<String> wrongGroups;
    public final List<String> missedGroups;
    public final List<String> misclassified;

    private Evaluation(int expectedGroups, int foundGroups, int correctGroups, int expectedBreakItems,
                       int correctlyClassified, List<String> wrongGroups, List<String> missedGroups,
                       List<String> misclassified) {
        this.expectedGroups = expectedGroups;
        this.foundGroups = foundGroups;
        this.correctGroups = correctGroups;
        this.expectedBreakItems = expectedBreakItems;
        this.correctlyClassified = correctlyClassified;
        this.wrongGroups = wrongGroups;
        this.missedGroups = missedGroups;
        this.misclassified = misclassified;
    }

    public static Evaluation of(ScenarioGenerator.Scenario truth, ReconResult result) {
        Map<String, String> canon = truth.interchangeable;
        Set<String> expected = new HashSet<>();
        for (String k : truth.expectedPairs) {
            expected.add(canonical(k, canon));
        }
        Set<String> found = new HashSet<>();
        List<String> wrong = new ArrayList<>();
        int correct = 0;
        for (Match m : result.matches) {
            String k = canonical(ScenarioGenerator.key(m.statementIds, m.ledgerIds), canon);
            found.add(k);
            if (expected.contains(k)) {
                correct++;
            } else {
                wrong.add(m.id + " " + m.rule + " " + k);
            }
        }
        List<String> missed = new ArrayList<>();
        for (String k : expected) {
            if (!found.contains(k)) {
                missed.add(k);
            }
        }

        Map<String, String> actualType = new HashMap<>();
        for (Break b : result.breaks) {
            for (String id : b.statementIds) {
                actualType.putIfAbsent(id, b.type.name());
            }
            for (String id : b.ledgerIds) {
                actualType.putIfAbsent(id, b.type.name());
            }
        }
        int classified = 0;
        List<String> mis = new ArrayList<>();
        for (Map.Entry<String, String> e : truth.expectedBreaks.entrySet()) {
            String id = e.getKey();
            String got = actualType.get(id);
            if (got == null && canon.containsKey(id)) {
                // the interchangeable copy was flagged instead
                for (Map.Entry<String, String> c : canon.entrySet()) {
                    if (c.getValue().equals(canon.get(id)) && actualType.containsKey(c.getKey())) {
                        got = actualType.get(c.getKey());
                    }
                }
            }
            if (e.getValue().equals(got)) {
                classified++;
            } else {
                mis.add(id + " expected " + e.getValue() + " got " + got);
            }
        }
        return new Evaluation(expected.size(), found.size(), correct, truth.expectedBreaks.size(), classified, wrong,
                missed, mis);
    }

    private static String canonical(String key, Map<String, String> canon) {
        String[] parts = key.split("\\|", -1);
        List<String> a = new ArrayList<>();
        List<String> b = new ArrayList<>();
        for (String id : parts[0].split(",")) {
            if (!id.isEmpty()) {
                a.add(canon.getOrDefault(id, id));
            }
        }
        for (String id : parts[1].split(",")) {
            if (!id.isEmpty()) {
                b.add(canon.getOrDefault(id, id));
            }
        }
        return ScenarioGenerator.key(a, b);
    }

    public double matchPrecision() {
        return foundGroups == 0 ? 1 : (double) correctGroups / foundGroups;
    }

    public double matchRecall() {
        return expectedGroups == 0 ? 1 : (double) correctGroups / expectedGroups;
    }

    public double breakAccuracy() {
        return expectedBreakItems == 0 ? 1 : (double) correctlyClassified / expectedBreakItems;
    }
}
