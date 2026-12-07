# Nostro reconciliation, from scratch

## Nostro and vostro

A bank cannot hold US dollars in a vault in Frankfurt and send them by courier. To make and receive
payments in a currency, it keeps an account with a bank in that currency's home market, its
**correspondent**. From the bank's side that account is a **nostro** ("ours, held by you"). From the
correspondent's side the same account is a **vostro** ("yours, held by us").

Every payment the bank sends or receives in that currency moves money on the nostro account. So there are
always two records of the same money:

- the **correspondent's statement** of the account (what really happened to the cash), and
- the bank's **own ledger** for the account (what the bank thinks happened, booked by its payment systems).

Reconciliation is agreeing the two, every day, and chasing whatever does not agree.

## The mirror

The statement is written from the correspondent's point of view: the balance is money *they owe us*. So
when a customer pays us 15,000:

| | Statement (correspondent's books) | Our ledger (our books) |
|---|---|---|
| Money arrives | **Credit** 15,000 (they owe us more) | **Debit** nostro 15,000 (our asset grows) |
| We pay a supplier 2,500 | **Debit** 2,500 | **Credit** nostro 2,500 |

A statement credit matches a ledger debit, and the other way round. The engine applies this mirror once,
up front, and compares everything through it.

## Statement formats

- **camt.053** (ISO 20022, XML) is the modern bank-to-customer statement. Balances are tagged (`OPBD`
  opening booked, `CLBD` closing booked), each entry has a status (only `BOOK` entries count; `PDNG` are
  pending), a credit/debit indicator, value and booking dates, and rich references such as `EndToEndId`.
- **MT940** (SWIFT FIN) is the older, line-based format still sent by many banks:
  `:60F:` opening balance, `:61:` statement line (value date, entry date, `C`/`D`/`RC`/`RD`, amount with a
  decimal comma, transaction type, references), `:86:` free-format details, `:62F:` closing balance.
  References are capped at 16 characters, which is one reason references arrive truncated.

## Why the two disagree

| What happened | What it looks like | Break type |
|---|---|---|
| The correspondent took its fee from an incoming payment | same reference, statement amount slightly lower | Charges difference |
| An intermediary truncated or re-keyed the reference | same amount and date, reference differs by a character or is missing | matched by the typo or amount-and-date pass |
| One transfer pays several invoices | one statement line, several ledger lines that add up to it | matched as a split settlement |
| The correspondent posted a payment twice | two identical statement lines, one ledger line | Duplicate on statement |
| Our system booked a payment twice | one statement line, two identical ledger lines | Duplicate in ledger |
| The correspondent charged an account fee or paid interest | statement line, nothing in the ledger | Unbooked charge / interest |
| Money arrived that nobody booked | statement credit, nothing in the ledger | Unidentified receipt |
| Money left that nobody recognises | statement debit, nothing in the ledger | Unexpected debit (always high severity) |
| We booked a payment that has not happened | ledger line, nothing on the statement, value date some days ago | Missing on statement |
| We booked a payment for today or tomorrow | ledger line, nothing on the statement, value date very recent | In transit (timing, no action) |

## Aging and severity

Breaks are aged in business days since their value date, because that is how long the money has been
wrong. Old breaks get escalated: a receipt that has not been applied for ten days is a customer complaint
waiting to happen, and a missing payment that old may never arrive. The buckets (0–2, 3–5, 6–10, over 10
days) match how operations teams usually report backlogs.

## The sign-off

At the end of the day a reconciler signs that:

1. the statement is internally consistent (opening + movements = closing), and
2. the difference between the statement and the ledger is fully explained by the listed open items.

The second line is the important one. If the open items only explain part of the difference, something
has been lost, and no amount of matching percentage makes up for that. This tool computes both and will
not report a clean result unless both hold.
