# 0009: Transactional outbox for integration events

## Decision
Events (`PaymentStatusChanged`, `BreakDetected`, `RefundExecuted`, `ReconciliationCompleted`) are inserted
into `outbox_events` in the same transaction as the state change. A relay claims them with `SKIP LOCKED`
and hands them to an `EventPublisher` port, retrying with backoff on failure.

## Consequences
- No dual-write bug: an event exists if and only if its change committed.
- Delivery is at-least-once; consumers deduplicate on the event id (a UUIDv7).
- The default publisher logs and re-publishes in-process. A Kafka or webhook publisher is one new adapter.
