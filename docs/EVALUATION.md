# Evaluation

## Method

1. **Generate.** `ScenarioGenerator` plants business events ("cases") on a nostro account for a given seed.
   Each case writes one or more statement and ledger entries and records the right answer: which entries
   belong together, and which break type any leftover should get. Case mix per 1,000 payments:

   | Case | Weight | | Case | Weight |
   |---|---:|---|---|---:|
   | Clean | 600 | | Duplicate on statement | 10 |
   | Value date shifted | 80 | | Duplicate in ledger | 10 |
   | Reference re-formatted | 40 | | Unbooked charge | 20 |
   | Reference typo | 45 | | Unbooked interest | 5 |
   | Reference dropped | 55 | | Unidentified receipt | 15 |
   | Charges deducted | 40 | | Unexpected debit | 5 |
   | Bulk settlement | 25 | | Missing on statement | 20 |
   | Partial receipts | 10 | | In transit | 30 |
   | Same-amount twins | 15 | | True ambiguity | 5 |

   The "twins" and "true ambiguity" cases are deliberately hard: same counterparty, same amount, close
   dates, no reference. They exist to tempt the engine into a confident wrong match.

2. **Write and read back.** In the tests, the scenario goes through the real file formats (camt.053, MT940,
   CSV) and the parsers, so the evaluation also covers parsing.

3. **Score.** `Evaluation` compares the engine's match groups with the answer key:
   - **precision**: of the groups the engine matched, how many are exactly right
   - **recall**: of the groups that should be matched, how many the engine found
   - **break accuracy**: of the entries that should be left open, how many got the right break type

   Duplicates are interchangeable (either copy may be the one that matches), and the scorer accepts both.

4. **Check the controls** on every run: the statement must add up, and the breaks must explain the whole
   difference.

## Keeping it honest

Tuning on the same data you report on gives flattering numbers. So:

- rules were developed on seeds 1–20,
- checked on held-out seeds 1001–1100 and 5001–5005 (which led to one more fix, below),
- and the final numbers in the README come from seeds 777001–777200, 778001–778020 and 779001–779005,
  run once after the last change.

## What changed along the way

| Stage | Precision | Recall | Break accuracy | What was wrong |
|---|---:|---:|---:|---|
| First complete run (seeds 1–20) | 99.83% | 99.78% | 99.45% | — |
| Charges pass requires an exact reference | 99.97% | 99.97% | 99.88% | sequential invoice numbers (`INV-2026-0041` / `-0042`) are 93% similar, so a fuzzy reference let a payment "absorb" its neighbour as a fee |
| Parties must not contradict; amount-and-date refuses clearly different references | | | | coincidental same-amount payments from different customers were paired |
| Charges skipped when several open entries share a reference | | | | partial receipts against one invoice looked like charges |
| Held-out 1001–1100, before the fee guard | 99.993% | 99.993% | 99.93% | a bank's own fee line could pair with a customer payment of the same amount |
| Bank charges and interest only match fee or interest ledger rows | | | | — |
| 20,000 payments/day stress test, before the split rework | | 98.9% | | bulk settlements missed when a counterparty had too many open entries; 1.9 s per run |
| Split pass searches the reference family first, counterparty pool only when small, indexed | | | | 704 ms per run |

Every fix is a rule a reconciler would recognise, not a threshold nudged until a number went up.

## Final results (untouched seeds)

| Statements × payments | Entries | Precision | Recall | Break accuracy | Control failures | Slowest run |
|---|---:|---:|---:|---:|---:|---:|
| 200 × 1,000 | 405,928 | 100% (183,608 / 183,608) | 100% (183,608 / 183,608) | 100% (26,171 / 26,171) | 0 | 84 ms |
| 20 × 5,000 | 202,934 | 99.999% (91,510 / 91,511) | 99.995% (91,510 / 91,515) | 99.985% (13,331 / 13,333) | 0 | 185 ms |
| 5 × 20,000 | 202,826 | 99.997% (91,668 / 91,671) | 99.987% (91,668 / 91,680) | 99.909% (13,198 / 13,210) | 0 | 704 ms |

Timings are single-threaded on a cloud container, engine only (no file parsing).

## Limits of this evaluation

- The generator encodes my understanding of how breaks arise. Real statements will have patterns it does
  not (bank-specific MT940 `:86:` layouts, FX conversions, recalls). Scores on real data would be lower,
  and the first thing to do with real data would be to add its patterns to the generator.
- At higher volumes the remaining errors are in pools of identical-looking entries. Below a certain point
  no rule can tell them apart without extra data (a remittance advice, an end-to-end ID), and the right
  behaviour is to flag them as ambiguous, which the engine does.

The `accuracyOnHeldOutScenarios` test keeps a floor (precision ≥ 99.9%, recall ≥ 99.5%, break accuracy ≥
99%) on 30 more seeds so a regression fails the build.
