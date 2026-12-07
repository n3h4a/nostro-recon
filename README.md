# Nostro Recon

**Reconciles a correspondent bank's statement against your own ledger, explains every difference as a
break with an owner and a next step, and proves the explanation adds up to the cent.**

Reads ISO 20022 **camt.053** and SWIFT **MT940** statements, and a ledger CSV. It runs as a command-line
end-of-day job or as a [**live dashboard in your browser**](https://n3h4a.github.io/nostro-recon/), where
nothing is uploaded.

[![CI](https://github.com/n3h4a/nostro-recon/actions/workflows/ci.yml/badge.svg)](https://github.com/n3h4a/nostro-recon/actions/workflows/ci.yml)
&nbsp;Java 21 · no runtime dependencies · MIT

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/dashboard-dark.png">
  <img alt="Dashboard: 94.1% matched automatically, 48 open breaks, 0.00 EUR unexplained, a bridge chart from ledger movement to statement movement by break type, breaks by age, and matches by rule" src="docs/img/dashboard-light.png">
</picture>

## The problem

A bank holds money in accounts at other banks, called *nostro* accounts. Every day the correspondent bank
sends a statement, and someone has to agree it with what the bank's own books say happened. The two never
agree on their own:

- the correspondent takes **its fee** out of an incoming payment, so 15,000.00 arrives as 14,975.00
- an intermediary **truncates or re-formats the reference**, so `INV-2026-0042` turns up as `INV20260042` or
  `INV-2026-0O42`
- a customer **pays three invoices in one transfer**, so one statement line has to be matched to three
  ledger lines
- a payment is **booked twice**, on either side
- **fees and interest** appear on the statement before anyone has booked them
- a payment booked today **won't reach the statement until tomorrow**

Each of these is a *break*. Unresolved breaks are money at risk: an unnoticed duplicate debit, a receipt
nobody can apply, a fee nobody checked. Banks staff whole teams to work through them, and regulators look
hard at reconciliation backlogs.

What a reconciler actually needs from a tool is not "here are the rows that didn't match". It needs:

1. as much as possible matched automatically, **without false matches** (a wrong match hides a real break)
2. every remaining difference **classified**, so it goes to the right team with the right action
3. **proof** that the open breaks account for the whole difference, so nothing is silently lost

That is what this does.

## What it does

```mermaid
flowchart LR
    S["Statement<br/>camt.053 or MT940"] --> C1{"Statement<br/>adds up?"}
    L[Ledger CSV] --> P
    C1 --> P
    subgraph P [Matching passes, strictest first]
      direction TB
      P1[1. Exact reference] --> P2[2. Reference with typos]
      P2 --> P3[3. Charges deducted]
      P3 --> P4[4. Amount and value date]
      P4 --> P5[5. Split / bulk settlement]
    end
    P --> D[Duplicates]
    D --> B[Classify what is left<br/>into breaks]
    B --> C2{"Breaks explain the<br/>whole difference?"}
    C2 --> R[Text · JSON · CSV · dashboard]
```

Each pass only sees what the stricter passes before it left open, so a weak rule never takes an entry a
strong rule could have matched. Every match records the rule, a confidence and a plain-English reason, for
example *"Reference matches; the statement shows 25.00 EUR less than booked, consistent with bank charges."*

### The mirror rule

The statement is the correspondent's view of *their* liability to us. Money arriving is a **credit** on
their statement and a **debit** to our nostro account in our books. Every comparison in the engine goes
through this mirror: a statement credit only ever matches a ledger debit. (Getting this backwards is the
classic first mistake in reconciliation code.)

### Matching passes

| Pass | Matches when | Guards against false matches |
|---|---|---|
| **Exact reference** | same normalised reference, amount and direction, value dates within the window | — |
| **Reference with typos** | same amount and direction; references ≥ 80% similar (Damerau–Levenshtein) | counterparty names must not contradict |
| **Charges deducted** | same reference; statement short by no more than the charge tolerance | exact reference only (sequential invoice numbers are 93% similar to each other); skipped when several open entries share the reference |
| **Amount and value date** | same amount and direction, within the date window, reference missing or garbled | refuses when both references exist and clearly differ, or the parties contradict; picks the most constrained entry first and records ties as ambiguous instead of guessing |
| **Split settlement** | one entry equals the sum of 2–4 entries on the other side | searches the same reference family first, then the same counterparty only when the pool is small; the subset must be unique |

### Break catalogue

| Break | Owner | Next step |
|---|---|---|
| Amount differs by bank charges | Finance – fees & charges | Book the difference to bank charges, or claim it back if sent OUR |
| Same payment twice on the statement | Payments Investigations | Claim the duplicate back from the correspondent |
| Debit on the statement with nothing in our books | Payments Investigations | Query it: error or unauthorised payment |
| Money received that we have not booked | Payments Investigations | Identify the payer and book it, or return the funds |
| Bank charge not yet booked | Finance – fees & charges | Check against the tariff and book |
| Interest not yet booked | Treasury | Check the rate and book |
| Booked by us, not on the statement | Payments Investigations | Chase the payment |
| Booked by us, value date too recent | Reconciliation team | Nothing yet, expected on the next statement |
| Same payment booked twice in our ledger | Operations – booking team | Reverse the duplicate booking |
| Several entries could be the match | Reconciliation team | Choose by hand; candidates are listed |

Breaks are aged in **business days** since value date and given a severity: duplicates, unexpected debits,
anything over the high-value threshold or older than the escalation limit is **high**; items in transit and
small fees are **low**.

### The two controls

1. **The statement adds up:** opening balance + entries = closing balance. If the file is truncated or
   tampered with, this fails and the run exits with code 1.
2. **Every difference is explained:** statement movement − ledger movement = the sum of the open breaks'
   effects, to the minor unit. This is the reconciler's sign-off. The dashboard draws it as a bridge from
   the ledger to the statement; if a break were missing or mis-sized, the last bar would not meet the line.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/breaks-dark.png">
  <img alt="Breaks table sorted by severity, with one row expanded to show the reason, next step, reference, counterparty and ledger entry" src="docs/img/breaks-light.png">
</picture>

## How accurate is it?

There is no public set of real bank statements with known answers, so the project generates its own: a
seeded generator plants realistic cases (18 kinds, from clean payments to charges deducted, typos, bulk
settlements, duplicates, unbooked fees, in-transit items and deliberately ambiguous twins), writes them out
as real camt.053 / MT940 / CSV files, and keeps the **answer key**. The engine is scored against that key.

I tuned the rules on one set of seeds and held out others. The final numbers below come from seeds that
were never looked at during tuning, run once:

| Statements × payments | Entries | Match precision | Match recall | Break classification | Control failures | Slowest run |
|---|---:|---:|---:|---:|---:|---:|
| 200 × 1,000 | 405,928 | **100%** (183,608 / 183,608) | **100%** | **100%** (26,171 / 26,171) | 0 | 84 ms |
| 20 × 5,000 | 202,934 | 99.999% | 99.995% | 99.985% | 0 | 185 ms |
| 5 × 20,000 | 202,826 | 99.997% | 99.987% | 99.909% | 0 | 704 ms |

The few misses at 20,000 payments a day come from crowded pools of same-counterparty, same-amount entries
where even a person would need more information. The engine marks those *ambiguous* rather than guessing.

How it got there (and what each fix was) is in [docs/EVALUATION.md](docs/EVALUATION.md). The honest
limitation: generated data is only as realistic as the generator. The cases are modelled on how these
problems really occur, but this has not been run on a bank's production statements.

Reproduce it yourself:

```bash
java -jar cli/target/nostro-recon.jar evaluate --runs 20 --cases 1000 --seed 500001
```

## Use it

**In the browser:** [n3h4a.github.io/nostro-recon](https://n3h4a.github.io/nostro-recon/). Generate a
sample day, or load your own statement and ledger CSV. The engine is the same Java code, compiled to
JavaScript with TeaVM; CI checks the browser build produces byte-for-byte the same output as the JVM.

**On the command line** (Java 21):

```bash
mvn -B package
```

```bash
java -jar cli/target/nostro-recon.jar samples/statement.camt053.xml samples/ledger.csv
```

```
Controls
  PASS  Statement adds up: opening 66,806,259.00 + entries 6,645,343.62 = closing 73,451,602.62
  PASS  Difference fully explained: statement - ledger = -2,444,437.89, open breaks account for -2,444,437.89

Matching
  286 of 304 statement entries matched automatically (94.1%)
      231  EXACT_REFERENCE
        9  FUZZY_REFERENCE
       13  CHARGES_DEDUCTED
       19  AMOUNT_AND_DATE
        8  SPLIT_SETTLEMENT

Open breaks: 48  (7 high, 14 medium, 27 low)
```

| Option | |
|---|---|
| `--format text\|json\|csv` | text report, full JSON, or open breaks as CSV for a case-management tool |
| `--fail-on high\|medium\|low\|none` | exit 1 if a break is at least this severe, or a control fails; gates an end-of-day job |
| `--date-window`, `--charge-tolerance`, `--aged-days` | matching tolerances |
| `generate [--seed --cases --currency --date] <dir>` | write a sample statement (both formats) and ledger |
| `evaluate [--runs --cases --seed]` | score the engine against generated answer keys |

The ledger CSV needs `id, value_date, currency, amount, side` (`DR`/`CR`, or a signed amount) and may have
`reference, counterparty, narrative`. Common header spellings are recognised.

## How it's built

```
core/   model (money in minor units, business-day calendar), camt.053 / MT940 / CSV parsers,
        the matching engine, breaks and controls, scenario generator, evaluation, reports
cli/    command line (shaded jar)
web/    TeaVM entry point: the core compiled to JavaScript for the dashboard
site/   the dashboard (plain HTML, CSS and JS; no framework)
```

A few decisions that matter in a finance setting (more in [docs/DESIGN.md](docs/DESIGN.md)):

- **Money is never a floating-point number.** Amounts are `long` minor units with ISO 4217 decimals
  (JPY 0, KWD 3), and the parsers reject an amount with more precision than its currency allows.
- **The XML reader refuses DOCTYPE**, so a hostile statement file cannot trigger XXE or entity expansion.
- **Deterministic.** The same inputs always give the same matches, IDs and order, on the JVM and in the
  browser, so a result can be reproduced during an audit.
- **No dependencies in the core**, so it can be dropped into an existing service.

30 tests cover the parsers (including reversals, year rollover in MT940 dates, CSV quoting), each
matching rule, the break types, both controls, file round trips, the CLI, and the held-out accuracy check.

For the domain itself, [docs/DOMAIN.md](docs/DOMAIN.md) explains nostro reconciliation from scratch.

## Limitations

- One account and currency per run (ledger rows in other currencies are counted and left out).
- No cross-day memory: a break that is resolved by tomorrow's statement is found again tomorrow, not
  carried forward and closed.
- MT940 dialects vary by bank; the common structured `:86:` forms are read, free text is kept as narrative.
- Holidays are not in the business-day calendar, only weekends.

---

An independent project by Neha Karamchandani. Not affiliated with or endorsed by any bank. All sample data
is generated; any resemblance to real accounts or companies is coincidental.
