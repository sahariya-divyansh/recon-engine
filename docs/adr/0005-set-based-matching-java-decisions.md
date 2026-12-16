# 0005: Set-based matching in SQL, decisions in Java

## Context
A day has millions of records across three sources. Matching them row by row from the application is N+1
queries; the benchmark measures the difference.

## Decision
A run is a pipeline of single SQL statements over the whole day:

| Step | What it does |
|---|---|
| `EXTRACT_INTERNAL` | Upserts our payments (with a few days of lookback) as `INTERNAL` entries |
| `GROUP_BY_TXN_REF` | Groups `INTERNAL` and `NPCI` entries by our payment id |
| `ASSIGN_RRN` | Copies the switch's RRN onto each group |
| `LINK_BANK_BY_RRN` | Attaches bank credits by RRN (from the UTR column or parsed from the narration) |
| `LINK_BANK_FUZZY` | Attaches credits without an RRN by payer, amount and time, only for a unique mutual best match (window functions) |
| `ORPHAN_BANK_CREDITS` | Gives still-unattributed credits past the settlement window a group of their own |
| `CLASSIFY` | Loads groups in keyset-paginated batches and runs the Java decision table |

The decision table (`BreakClassifier`) is pure Java because it is business logic that changes, must be
read by humans, and is tested exhaustively without a database (`BreakClassifierTest`).

Partial indexes on `group_id IS NULL` make each step proportional to the unmatched rows, not to the table.

## Consequences
- Matching is fast and every step is idempotent, so a crashed run can simply be repeated.
- Fuzzy matching never guesses: ties stay unmatched and become breaks for a human.
