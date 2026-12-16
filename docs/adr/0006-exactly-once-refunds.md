# 0006: Exactly-once refunds without distributed transactions

## Context
A refund is a call to a bank: it can time out after the money has moved, the worker can crash between the
call and recording the result, and several workers run in parallel. There is no transaction spanning our
database and the bank.

## Decision
Exactly-once *effect* from five layers, each of which closes a different gap:

1. **One refund per break:** `UNIQUE (break_id)`. A problem can never be refunded twice.
2. **Stable reference:** the same `refund_ref` is sent on every attempt, so a deduplicating bank sees one refund.
3. **No blind retries:** after any ambiguous outcome (timeout, crash, expired lease) the state is
   `OUTCOME_UNKNOWN`, and the next attempt asks the bank for the status before resubmitting.
4. **Leases with fencing tokens:** a worker claims a refund with `FOR UPDATE SKIP LOCKED`, gets a lease that
   must be at least twice the bank timeout (checked at startup), and every write is conditional on its
   token, so a slow worker that lost its lease cannot overwrite the new owner.
5. **No network I/O inside a database transaction:** claim, call the bank, then record.

## Proof
`CrashRecoveryIT` runs eight concurrent workers against a bank that rejects, times out before *and after*
executing, and does **not** deduplicate, while the workers crash at random points. It asserts every refund
was executed by the bank exactly once and the ledger nets to zero.
