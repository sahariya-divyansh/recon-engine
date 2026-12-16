# 0004: Ledger invariants enforced by the database

## Context
"No rupee is created or lost" must hold even if a future code path, a migration script or an operator with
`psql` gets it wrong.

## Decision
Double-entry bookkeeping (debits positive, credits negative) with invariants in PostgreSQL itself:

1. **Balanced entries.** A journal entry and all of its legs are written by one statement (a data-modifying
   CTE). Statement-level `AFTER INSERT` triggers with transition tables then check, for the whole batch at
   once, that every entry has at least two legs, that its legs sum to zero, and that no legs were added to
   an entry written earlier.
2. **Append-only.** `UPDATE` and `DELETE` on `journal_entries` and `postings` raise an error. Corrections
   are new, reversing entries.
3. **Balances cannot drift.** `account_balances` is maintained by a *statement-level* trigger with a
   transition table, so a batch of 5,000 postings becomes one aggregated `UPDATE` per account, taken in a
   consistent order to avoid deadlocks.
4. **Idempotency.** Every entry has a unique business key (`payment-success:<id>`, `refund-executed:<id>`),
   so replaying an event cannot post twice.

`LedgerIT` bypasses the application and proves the database rejects violations: unbalanced entries,
single-leg entries, entries without legs, legs appended to an old entry, unknown accounts, and any update
or delete.

### Why statement-level and not deferred row-level triggers
The first version used `DEFERRABLE INITIALLY DEFERRED` constraint triggers, the textbook approach. They
are row-level, so at `COMMIT` they ran one aggregate sub-query per posting and per entry. The benchmark's
`pg_stat_statements` profile showed 1.35 million of them for a 200k-payment day, the largest single cost
in reconciliation. The statement-level version does the same validation in two set-based queries per
batch. Each check is written as a correlated scalar sub-query, so it is always an index probe per entry:
transition tables have no statistics, and an anti-join there was once planned as a hash over all of
`postings`, which made the cost quadratic.

The same reasoning removed the per-row foreign key from `postings.account_code`. Every posting already
flows through the balance trigger into `account_balances`, whose foreign key to `ledger_accounts` rejects
an unknown account once per account per batch rather than once per row.

## Consequences
- An entry cannot be written leg by leg across statements. `JdbcLedgerStore` is the only writer and always
  writes a batch in one statement; anything else is rejected by the database.
- Hot accounts (`NODAL_BANK`) serialise writers on one row. Batching (one row update per transaction, not
  per posting) keeps this cheap; at much higher volume the account would be split into sub-accounts that
  are summed when read.
