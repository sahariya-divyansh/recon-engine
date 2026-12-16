# 0010: Audit trail written by triggers

## Decision
Row-level triggers on `payments` (status changes), `breaks`, `break_resolutions` and `refunds` (status
changes) write to `audit_log`, storing only the columns that changed. The acting user comes from
`current_setting('app.actor')`, which `ActorAwareTransactionManager` sets at the start of every transaction
from the authenticated user or the named background job.

## Consequences
- No code path can forget to audit, including manual SQL (attributed to `db:<role>`).
- One extra statement per transaction to set the actor. Accepted.
