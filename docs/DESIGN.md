# Design notes

## Money

Amounts are `long` minor units. `Money.decimals` knows ISO 4217 exponents (0 for JPY, KRW and others;
3 for BHD, KWD, JOD, OMR, TND; 2 otherwise). Parsing rejects digits beyond the currency's precision unless
they are zeros, so `12.345 EUR` is an error rather than a silent rounding. MT940 decimal commas and CSV
thousands separators are handled by the parsers. Nothing in the engine uses `double` for an amount.

## Dates

`Day` is an epoch-day integer with its own civil-calendar conversion. The business-day difference is
O(1): each date maps to a business-day index (weekends count as the Friday before), and the difference of
two indices is the number of business days between them. A test checks it against a brute-force count for
2,400 date pairs. There is no holiday calendar; that would be the next addition.

## Parsing

- **camt.053**: a small hand-written XML reader. It rejects `<!DOCTYPE`, so there is no external entity
  resolution or entity expansion to exploit. Namespaces are ignored by local name, so versions 001.02 to
  001.13 read the same. Only `BOOK` entries count; reversal indicators flip the side.
- **MT940**: tags are split on line-start `:NN[a]:` markers, so `:86:` continuation lines join correctly.
  `RC`/`RD` reversals, the funds code, and the `MMDD` entry date with year rollover are handled.
- **CSV**: RFC 4180 quoting, header aliases (`value date`, `valueDate`, `dr_cr` …), a signed amount or a
  side column.

All parse errors carry a line number.

## Engine

`Reconciler.run` keeps two `boolean[]` "done" arrays and runs the passes in order of strictness. Values
used repeatedly (normalised references, normalised party names, the mirrored side) are computed once.
Each pass that could be quadratic is indexed: exact reference by a hash key, charges by reference, split
settlements by reference root and by counterparty, with a pool-size limit on the counterparty search.

The amount-and-date pass is the one most likely to make a confident mistake, so it:

- counts candidates for each entry and assigns the **most constrained** entries first,
- breaks ties by date distance, then reference similarity, then input order,
- records entries that still have more than one equally good candidate as **ambiguous** instead of
  picking one.

After matching, remaining entries that duplicate an already-matched entry (same reference and amount) are
flagged as duplicates; everything else is classified by side, type code and age. Each break stores its
signed effect on (statement − ledger), which is what makes the "difference explained" control exact.

## Determinism

No `HashMap` iteration order reaches the output: summaries iterate enum values, the generator uses a
`TreeMap`, and IDs are assigned in a fixed order. The PRNG is xorshift64*, written out so it behaves the
same in Java and in the TeaVM-compiled JavaScript. `scripts/check-js-parity.mjs` generates five scenarios
(EUR, USD, JPY, KWD; 50 to 1,500 payments) in both runtimes and requires the generated files and the
reconciliation JSON to be byte-for-byte identical.

To keep the core compilable by TeaVM it avoids `java.time`, `javax.xml`, `String.format` and records.

## Output

- **Text** for a person at a terminal: controls first, then the match summary, then breaks by severity.
- **JSON** with every match and break; amounts as both minor units and decimal strings.
- **CSV** of open breaks, one row each, with owner and action, ready for a case-management import.
- **Exit codes** for scheduling: 0 clean, 1 a control failed or a break reached `--fail-on`, 2 bad input.
