# Architecture

## System context

```mermaid
flowchart LR
    merchant([Merchant checkout]) -->|create payment| RE
    switch([NPCI UPI switch]) -->|callbacks, status checks| RE
    switch -->|daily settlement report| RE
    bank([Sponsor bank]) -->|nodal account statement| RE
    RE -->|refund API| bank
    ops([Operations team]) -->|review breaks, approve| RE
    RE[recon-engine] -->|events| consumers([Other systems])
    RE --> pg[(PostgreSQL)]
```

In this repository NPCI and the bank are replaced by the `simulator` module, which implements the same
ports and fails the way the real systems do.

## Modules

```mermaid
flowchart TB
    subgraph adapters[Adapters]
      web[REST controllers]
      jdbc[JDBC / COPY repositories]
      sched[Schedulers]
      sim[Simulator gateways]
    end
    subgraph core[Application + domain]
      payment --> ledger
      payment --> outbox
      refund --> ledger
      refund --> outbox
      recon --> payment
      recon --> refund
      recon --> ledger
      recon --> outbox
      ingestion --> recon
      reporting
    end
    web --> core
    sched --> core
    core -. ports .-> jdbc
    core -. ports .-> sim
```

Rules (enforced by `ArchitectureTest`): domain classes are plain Java; application code reaches the outside
world only through ports; no module cycles; nothing depends on the simulator.

## Flow 1: a payment

```mermaid
sequenceDiagram
    participant M as Merchant
    participant API as PaymentController
    participant S as PaymentService
    participant DB as PostgreSQL
    participant SW as UPI switch
    M->>API: POST /payments (Idempotency-Key)
    API->>DB: claim key (INSERT ... ON CONFLICT DO NOTHING)
    API->>S: initiate
    S->>DB: tx1: insert INITIATED (+ safety-net status check)
    S->>SW: collect (no transaction open)
    SW-->>S: SUCCESS / FAILED / timeout
    S->>DB: tx2: compare-and-set status, ledger entry, outbox event
    API->>DB: store response for replays
    Note over S,SW: timeouts become PENDING and are polled with backoff;<br/>whatever is still unresolved is settled by reconciliation
```

## Flow 2: a reconciliation run

```mermaid
sequenceDiagram
    participant J as ReconRunService
    participant L as Advisory lock
    participant DB as PostgreSQL
    participant C as BreakClassifier
    J->>L: pg_try_advisory_lock (else 409)
    J->>DB: start or resume job_runs row
    loop each matching step (one SQL statement each)
        J->>DB: step + checkpoint, one transaction
    end
    loop keyset batches of open groups
        J->>DB: load snapshots
        J->>C: classify (pure Java)
        J->>DB: group status, ledger, breaks, auto-actions, events, checkpoint (one transaction)
    end
    J->>DB: REFRESH MATERIALIZED VIEW CONCURRENTLY
```

## Flow 3: a refund

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> IN_FLIGHT: claimed (SKIP LOCKED, lease + token)
    RETRY_SCHEDULED --> IN_FLIGHT: claimed
    OUTCOME_UNKNOWN --> IN_FLIGHT: claimed, status check first
    IN_FLIGHT --> IN_FLIGHT: lease expired (crash), status check first
    IN_FLIGHT --> SUCCEEDED: bank executed
    IN_FLIGHT --> RETRY_SCHEDULED: bank rejected (retryable)
    IN_FLIGHT --> OUTCOME_UNKNOWN: timeout
    IN_FLIGHT --> DEAD: attempts exhausted / not retryable
    DEAD --> OUTCOME_UNKNOWN: supervisor retry
    SUCCEEDED --> [*]
```

## Break lifecycle

```mermaid
stateDiagram-v2
    [*] --> AUTO_RESOLVING: auto refund
    [*] --> RESOLVED: auto confirm / auto fail
    [*] --> AWAITING_REVIEW: needs a human
    AWAITING_REVIEW --> PENDING_APPROVAL: operator proposes
    PENDING_APPROVAL --> AWAITING_REVIEW: supervisor rejects
    PENDING_APPROVAL --> AUTO_RESOLVING: supervisor approves refund
    PENDING_APPROVAL --> RESOLVED: supervisor approves write-off / accept
    AUTO_RESOLVING --> RESOLVED: refund executed
    AUTO_RESOLVING --> AWAITING_REVIEW: refund dead
```

## Where the money goes

| Event | Debit | Credit |
|---|---|---|
| Payment succeeds | `SETTLEMENT_RECEIVABLE` (gross) | `MERCHANT_PAYABLE:<id>` (net), `MDR_INCOME`, `GST_PAYABLE` |
| Bank credit matched | `NODAL_BANK` | `SETTLEMENT_RECEIVABLE` |
| Credit that must go back (debited-but-failed, duplicate, unexpected) | `NODAL_BANK` | `CUSTOMER_REFUND_PAYABLE` |
| Credit nobody can explain yet | `NODAL_BANK` | `SUSPENSE` |
| Refund executed | `CUSTOMER_REFUND_PAYABLE` | `NODAL_BANK` |
| Reviewer approves refund from suspense | `SUSPENSE` | `CUSTOMER_REFUND_PAYABLE` |
| Reviewer writes off a missing credit | `RECON_WRITE_OFF` | `SETTLEMENT_RECEIVABLE` |

`GET /api/v1/reports/nodal-proof` checks that the ledger's nodal balance equals bank credits booked minus
refunds paid; the integration tests assert the difference is exactly zero.
