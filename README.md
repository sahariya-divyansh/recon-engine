# recon-engine

**A UPI payment reconciliation and auto-refund engine.** Every day it matches a payment aggregator's own records
against the NPCI settlement report and the nodal bank statement. It classifies every disagreement, and it gets
money back to customers who were debited for payments that never went through. It refunds each customer exactly
once, inside the RBI turnaround time, with a double-entry ledger that proves where every rupee is.

[![CI](https://github.com/sahariya-divyansh/recon-engine/actions/workflows/ci.yml/badge.svg)](https://github.com/sahariya-divyansh/recon-engine/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-blue)
![Spring Boot 4](https://img.shields.io/badge/Spring%20Boot-4.2-brightgreen)
![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16-336791)

---

## The problem

UPI moves billions of transactions a month, and a small fraction of them go wrong in the same expensive way. The
payer's bank debits the customer, a timeout swallows the response, and the aggregator's record says `FAILED` or
`PENDING` while the money sits in its nodal account. The customer calls support, the merchant ships nothing, and
under the RBI's
[harmonised TAT framework](https://www.rbi.org.in/Scripts/NotificationUser.aspx?Id=11693) the aggregator owes
**₹100 for every day** the refund is late.

Finding those transactions means comparing three sources that never agree on the first try:

| Source | Arrives | Knows |
|---|---|---|
| Internal payments | real time | our payment id and what *we* think happened |
| NPCI settlement report | T+1 | the RRN and what the *switch* thinks happened (incl. `DEEMED`) |
| Nodal bank statement | T+1 | what money *actually* arrived, often with the RRN buried in free-text narration |

At platform scale this happens tens of millions of times a day. It has to survive late files, duplicate credits,
missing RRNs, crashed jobs and a bank API that times out *after* executing a refund. It also has to stand up to an
auditor asking where a specific ₹4,999 went. This project is that engine. [docs/domain-primer.md](docs/domain-primer.md)
explains the domain in five minutes.

## What it does

```mermaid
flowchart LR
    subgraph Inputs
        P[Payments API<br/>+ switch callbacks]
        N[NPCI report CSV]
        B[Bank statement CSV]
    end
    P --> L[(Double-entry<br/>ledger)]
    N --> I[Streaming ingestion<br/>COPY, quarantine]
    B --> I
    I --> R[Reconciliation run<br/>set-based SQL matching]
    P --> R
    R --> C{Break classifier<br/>14 break types}
    C -->|money owed to customer| RF[Refund pipeline<br/>exactly-once]
    C -->|our status is wrong| PS[Payment state<br/>correction]
    C -->|needs a human| MR[Maker-checker<br/>review queue]
    RF --> L
    PS --> L
    MR --> L
    L --> REP[Reports: TAT,<br/>aging, nodal proof]
```

- **Payments** with idempotent creation, switch callbacks, and a stuck-payment resolver that polls the switch with
  jittered backoff. MDR and 18% GST are booked to the ledger at success.
- **Ingestion** of NPCI and bank files, streamed and hashed (a duplicate upload is rejected), parsed in chunks and
  bulk-loaded with `COPY`. Malformed lines are quarantined with a reason instead of failing the file.
- **Matching** done entirely in set-based SQL. It groups by our transaction reference, links bank credits by RRN,
  and falls back to fuzzy matching (payer VPA + exact amount + time window, mutual best match with window
  functions) when the bank dropped the RRN.
- **Classification** by a pure, table-tested domain function into 14 break types: `DEBITED_NOT_CONFIRMED`,
  `DUPLICATE_CREDIT`, `LATE_SUCCESS`, `FALSE_SUCCESS`, `UNIDENTIFIED_CREDIT`, `AMOUNT_MISMATCH` and more. Each has a
  severity, a funds location, a resolution action and an RBI deadline.
- **Auto-resolution.** Customer money in our account is refunded automatically, payments we got wrong are
  corrected, and everything else goes to a maker-checker queue where the approver must be a different person
  from the proposer.
- **Refunds** with leases, fencing tokens, retries, a dead-letter state and a status check before any resubmission.
  A timeout never turns into a double refund.
- **Reports**: daily reconciliation summary (materialized view), break aging, refund TAT with the compensation owed,
  merchant fee statements, and a *nodal proof* showing that the ledger and the bank agree to the paisa.

## Guarantees and the tests that prove them

The claims are tested end to end against real PostgreSQL (Testcontainers), not mocked.

| Guarantee | How it is enforced | Proven by |
|---|---|---|
| The ledger always balances | Statement-level triggers reject any entry whose legs don't sum to zero, that has fewer than two legs, or that gains legs later; tables are append-only | `LedgerIT` |
| Reconciliation is correct | A seeded generator produces 14 real-world scenarios with known answers; every one of 20,000 transactions must land on its expected outcome | `ReconciliationIT` |
| Re-running a day changes nothing | Idempotent SQL (`ON CONFLICT`, anti-joins) and ledger idempotency keys | `ReconciliationIT` |
| A late duplicate credit reopens a matched group | Look-back window plus re-open CTE, posting only the delta | `ReconciliationIT` |
| A crashed run resumes where it stopped | Advisory lock + checkpoint per step in `job_runs`; each batch commits its checkpoint atomically | `CrashRecoveryIT` |
| **Each refund is executed by the bank exactly once** | Lease + fencing token, status check before resubmit, unique `refund_ref` per break | `CrashRecoveryIT`: 8 concurrent workers, random crashes before and after the bank call, a bank that times out after executing and does **not** deduplicate. Every refund is executed exactly once. |
| Money is conserved | Every classification's funds movement sums to what actually arrived | `BreakClassifierTest` (27-row decision table) |
| Four-eyes on manual resolutions | DB `CHECK` plus service rule; one pending proposal per break (partial unique index) | `ReviewWorkflowIT` |
| Every change is attributable | Trigger-based audit log storing changed columns and the acting user | `ReviewWorkflowIT` |
| Architecture stays clean | ArchUnit: pure domain, ports in application, adapters isolated per module, no cycles | `ArchitectureTest` |

## Benchmark

`make bench` generates one business day, ingests both files and reconciles it twice: the same day, then the next
day after the settlement window. Measured on a 4 vCPU / 16 GB cloud container, with the application and
PostgreSQL 16 (in Docker, tuned as in `docker-compose.yml`, `fsync=off` for the test database) sharing the
same CPUs:

| One business day | |
|---|---|
| Transactions | 1,000,000 |
| Records reconciled (internal + NPCI + bank) | 2,917,629 |
| Breaks detected and classified | 59,902 |
| Generate the day and ingest both files (`COPY`) | 243 s |
| Run 1: match, classify, post to ledger, open breaks and refunds | 364 s (≈ 8,000 records/s) |
| Run 2, next day: late items and orphan credits | 30 s |

| Linking 45,026 bank credits by RRN | |
|---|---|
| Row by row (one `SELECT` + one `UPDATE` per line) | 19.9 s |
| Set-based (one statement) | 0.78 s |
| Speed-up | 25.6× |

A full day finishes well inside a nightly batch window on one modest machine. The time is spread across
real work (about 5 million ledger postings, 2 million group assignments, 1 million classifications), and no
single step dominates.

The second table is the case for doing matching in the database. The same RRN-linking step done row by row
(one lookup and one update per bank line, the way an ORM loop would) is an order of magnitude slower than
one `UPDATE … FROM`, even with fresh statistics and a perfect index for every lookup.

### How it got there

Each run logs a timing per step (also exported as the `recon.run.step.duration` metric), and the benchmark
dumps the top statements from `pg_stat_statements`, including SQL that runs inside triggers. Those
profiles drove every change:

| Finding | Change |
|---|---|
| A naive lookup ignored its index: `char(12)` columns compared with a `text` parameter force a cast on the column | All fixed-width identifiers are `text` with a `CHECK` on the format |
| Row-level deferred constraint triggers ran 1.35 million balance sub-queries for a 200k-payment day | An entry and its legs are written by one CTE statement and validated by statement-level triggers over transition tables ([ADR-0004](docs/adr/0004-ledger-invariants-in-the-database.md)) |
| The first statement-level check became quadratic: no statistics on transition tables, so the planner hashed all of `postings` per batch | Checks written as correlated scalar sub-queries, so each is an index probe per entry |
| A foreign key on `postings.account_code` cost a million per-row lookups, yet was redundant | Removed; the balance trigger's write to `account_balances` already enforces the account exists, once per account per batch |
| Set-based steps grew faster than linearly at 1M: stock PostgreSQL settings spilled hash joins and checkpointed during bulk writes | Server tuning (`shared_buffers`, `work_mem`, `max_wal_size`) in `docker-compose.yml` and the test container |

Together these took the 1M-transaction day from 438 s to 364 s for run 1, and from 337 s to 243 s for
generation and ingestion. Ledger writes alone went from 70 s to 39 s on the 200k profile.

## Architecture

A **modular monolith** with hexagonal modules. It is one deployable unit, and the module boundaries are enforced by
tests so any module could be extracted later. [ADR-0001](docs/adr/0001-modular-monolith-hexagonal.md) explains why
this beats microservices here.

```
com.reconengine
├── shared       Money, clock, UUIDv7, errors, security, idempotency, crash-safe jobs
├── ledger       Double-entry journal, balances, trial balance
├── payment      Payments, merchants, fees, switch gateway port, stuck-payment resolver
├── ingestion    Streaming NPCI/bank file parsers, quarantine, COPY loader
├── recon        Matching runs, break classifier, auto-resolution, maker-checker review
├── refund       Exactly-once refund pipeline, bank gateway port
├── outbox       Transactional outbox and relay
├── reporting    Read models: summary, aging, TAT, nodal proof, fees
└── simulator    UPI switch, bank and scenario generator (dev/test only; nothing depends on it)
```

Each module follows `domain` (pure Java, no framework) → `application` (use cases and ports) → `adapter` (web,
JDBC). See [docs/architecture.md](docs/architecture.md) for the flows and the money-movement table, and
[docs/data-model.md](docs/data-model.md) for the schema.

### Design decisions

| # | Decision |
|---|---|
| [0001](docs/adr/0001-modular-monolith-hexagonal.md) | Modular monolith with hexagonal modules |
| [0002](docs/adr/0002-plain-sql-not-orm.md) | Plain SQL over JDBC, no ORM |
| [0003](docs/adr/0003-money-as-integer-paise.md) | Money as integer paise |
| [0004](docs/adr/0004-ledger-invariants-in-the-database.md) | Ledger invariants enforced by the database |
| [0005](docs/adr/0005-set-based-matching-java-decisions.md) | Set-based matching in SQL, decisions in Java |
| [0006](docs/adr/0006-exactly-once-refunds.md) | Exactly-once refunds over an at-least-once bank API |
| [0007](docs/adr/0007-skip-locked-work-queues.md) | `SKIP LOCKED` work queues instead of a message broker |
| [0008](docs/adr/0008-partition-recon-entries-by-date.md) | Range-partition reconciliation entries by business date |
| [0009](docs/adr/0009-transactional-outbox.md) | Transactional outbox for events |
| [0010](docs/adr/0010-trigger-based-audit.md) | Trigger-based audit log |
| [0011](docs/adr/0011-crash-safe-batch-jobs.md) | Crash-safe, resumable batch jobs |

### Database techniques used

Statement-level triggers with transition tables (ledger validation and balances), monthly range partitioning with
on-demand partition creation, partial and partial-unique indexes, `INSERT … ON CONFLICT` idempotency,
data-modifying CTEs, window functions for mutual-best matching, `COPY` bulk loading, `unnest` batch inserts,
`FOR UPDATE SKIP LOCKED` queues, advisory locks, materialized views refreshed `CONCURRENTLY`, compare-and-set
state transitions, and `CHECK` constraints that encode the state machine.

## Quick start

Requires Docker and JDK 21. Everything is free and runs locally.

```bash
make up                 # PostgreSQL + the app on :8080
make demo               # generate 50k transactions, reconcile, print every report
make observability      # optional: Prometheus on :9090, Grafana on :3000 (dashboard provisioned)
```

API docs: <http://localhost:8080/swagger-ui.html>. Development users (HTTP Basic, password = username):
`merchant`, `switch`, `operator`, `supervisor`, `admin`.

```bash
make test               # unit + architecture tests, no Docker
make verify             # everything CI runs, including integration tests
make bench              # benchmark; BENCH_TX=200000 make bench for a quicker run
```

## API tour

```bash
# Register a merchant (MDR in basis points), then take a payment.
# Idempotency-Key is required; replaying it returns the stored response with Idempotent-Replayed: true.
curl -u admin:admin -H 'Content-Type: application/json' localhost:8080/api/v1/merchants \
  -d '{"id":"CHAI_POINT","name":"Chai Point","vpa":"chaipoint@okaxis","mdrBps":30}'
curl -u merchant:merchant -H 'Idempotency-Key: 4f1c2a9e-ord-1' -H 'Content-Type: application/json' \
  localhost:8080/api/v1/payments \
  -d '{"merchantId":"CHAI_POINT","merchantOrderId":"ORD-1","payerVpa":"asha@okbank","amountPaise":49900}'

# Upload the day's files
curl -u operator:operator -F source=NPCI -F businessDate=2026-12-15 -F file=@npci.csv localhost:8080/api/v1/statements
curl -u operator:operator -F source=BANK -F businessDate=2026-12-15 -F file=@bank.csv localhost:8080/api/v1/statements

# Reconcile a day and look at what broke
curl -u operator:operator -H 'Content-Type: application/json' -X POST \
  'localhost:8080/api/v1/recon/runs?wait=true' -d '{"businessDate":"2026-12-15"}'
curl -u operator:operator 'localhost:8080/api/v1/breaks?status=AWAITING_REVIEW&type=AMOUNT_MISMATCH'

# Maker-checker: an operator proposes, a different person with the supervisor role approves
curl -u operator:operator -H 'Content-Type: application/json' -X POST \
  localhost:8080/api/v1/breaks/{id}/resolutions -d '{"action":"REFUND","note":"customer debit confirmed by bank"}'
curl -u supervisor:supervisor -H 'Content-Type: application/json' -X POST \
  localhost:8080/api/v1/breaks/{id}/resolutions/{proposalId}/approve -d '{"note":"checked"}'

# Reports
curl -u operator:operator localhost:8080/api/v1/reports/refund-tat
curl -u operator:operator localhost:8080/api/v1/reports/nodal-proof
```

| Area | Endpoints |
|---|---|
| Payments | `POST /api/v1/payments`, `GET /api/v1/payments/{id}`, `POST /api/v1/switch/callbacks`, `/api/v1/merchants` |
| Files | `POST /api/v1/statements`, `GET /api/v1/statements?businessDate=`, `GET /api/v1/statements/{id}`, `GET /api/v1/statements/{id}/quarantine` |
| Reconciliation | `POST /api/v1/recon/runs`, `GET /api/v1/recon/runs?businessDate=` |
| Breaks | `GET /api/v1/breaks`, `GET /api/v1/breaks/{id}`, `…/history`, `…/resolutions`, `…/approve`, `…/reject` |
| Refunds | `GET /api/v1/refunds`, `GET /api/v1/refunds/{id}`, `POST /api/v1/refunds/{id}/retry` |
| Ledger & reports | `GET /api/v1/ledger/trial-balance`, `GET /api/v1/reports/{recon-summary, break-aging, refund-tat, nodal-proof, merchant-fees}` |
| Operations | `/actuator/health`, `/actuator/prometheus` |

## Tech stack

Java 21 (records, sealed types, pattern matching, virtual threads) · Spring Boot 4 · PostgreSQL 16 · Flyway ·
plain JDBC · Testcontainers · ArchUnit · JUnit 5 + AssertJ · Micrometer + Prometheus + Grafana · ECS structured
logging · springdoc OpenAPI · Spotless · JaCoCo · GitHub Actions · Docker.

## Scope

This is a complete engine, but some boundaries are deliberate:

- **NPCI and the bank are simulated.** The switch and bank sit behind ports (`UpiSwitchGateway`, `RefundGateway`),
  and the simulator injects realistic faults: timeouts before and after execution, rejections, missing RRNs and
  duplicate credits. A real integration means writing one adapter per port.
- **Events go to a log publisher.** The outbox is real and transactional, and swapping `LoggingEventPublisher` for
  Kafka is a single adapter.
- **Single tenant, no UI.** Multi-tenancy, a Kafka/CDC ingestion path and an operator console are the natural next
  steps.

## License

[MIT](LICENSE)
