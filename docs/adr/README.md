# Architecture decision records

Each record states the context, the decision, and what it costs. They are short on purpose.

| # | Decision |
|---|---|
| [0001](0001-modular-monolith-hexagonal.md) | Modular monolith with hexagonal modules |
| [0002](0002-plain-sql-not-orm.md) | Plain SQL through `JdbcClient`, no ORM |
| [0003](0003-money-as-integer-paise.md) | Money as integer paise |
| [0004](0004-ledger-invariants-in-the-database.md) | Ledger invariants enforced by the database |
| [0005](0005-set-based-matching-java-decisions.md) | Set-based matching in SQL, decisions in Java |
| [0006](0006-exactly-once-refunds.md) | Exactly-once refunds without distributed transactions |
| [0007](0007-skip-locked-work-queues.md) | Work queues on PostgreSQL with `SKIP LOCKED` |
| [0008](0008-partition-recon-entries-by-date.md) | Range-partition `recon_entries` by business date |
| [0009](0009-transactional-outbox.md) | Transactional outbox for integration events |
| [0010](0010-trigger-based-audit.md) | Audit trail written by triggers |
| [0011](0011-crash-safe-batch-jobs.md) | Crash-safe batch jobs: advisory lock + checkpoints |
