# 0007: Work queues on PostgreSQL with SKIP LOCKED

## Decision
Refunds, payment status checks and outbox events are queues stored in their own tables. Workers claim
batches with `SELECT ... FOR UPDATE SKIP LOCKED`: concurrent workers skip rows another worker holds
instead of waiting, so throughput scales with workers and no row is processed twice concurrently. Due rows
are found through partial indexes (`WHERE status IN (...)`) that contain only pending work.

## Why not a message broker
The work items are already rows that must change state atomically with ledger postings. Keeping the queue
in the same database gives that atomicity for free. A broker can still be added for fan-out to other
systems via the outbox (ADR 0009).
