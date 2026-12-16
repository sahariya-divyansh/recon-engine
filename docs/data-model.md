# Data model

```mermaid
erDiagram
    merchants ||--o{ payments : receives
    merchants ||--|| ledger_accounts : "has payable account"
    ledger_accounts ||--o{ postings : ""
    journal_entries ||--|{ postings : "2+ legs, sum = 0"
    ledger_accounts ||--|| account_balances : "maintained by trigger"
    statement_files ||--o{ recon_entries : "accepted lines"
    statement_files ||--o{ quarantined_lines : "rejected lines"
    recon_groups ||--o{ recon_entries : "INTERNAL / NPCI / BANK legs"
    recon_groups ||--o| breaks : "at most one"
    breaks ||--o{ break_resolutions : "maker-checker"
    breaks ||--o| refunds : "at most one"
```

| Table | Notes |
|---|---|
| `payments` | UUIDv7 primary key; `UNIQUE (merchant_id, merchant_order_id)`; partial unique index on `rrn`; partial index on due status checks |
| `idempotency_keys` | `(scope, key)` primary key, request hash, stored response, lock expiry for crashed owners |
| `journal_entries`, `postings` | Append-only; an entry and its legs are written by one statement and validated by statement-level triggers (balanced, at least two legs, no legs added later) |
| `account_balances` | Maintained by a statement-level trigger with a transition table |
| `statement_files` | `UNIQUE (sha256)`: the same file is never ingested twice |
| `recon_entries` | Range-partitioned by `business_date`; partial indexes on unmatched rows; fuzzy-match index on `(payer_vpa, amount_paise, txn_at)` |
| `recon_groups` | One per real-world transaction; `booked_*` columns make late-credit bookings incremental |
| `breaks` | `UNIQUE (group_id)`; TAT deadline; where the money sits (`funds_location`) |
| `break_resolutions` | `CHECK (decided_by <> proposed_by)`; partial unique index allows one pending proposal per break |
| `refunds` | `UNIQUE (break_id)`, `UNIQUE (refund_ref)`; lease and fencing token; `CHECK` that `IN_FLIGHT` has a lease |
| `outbox_events` | Partial index on unpublished events |
| `job_runs` | Checkpoints as `jsonb`; partial unique index allows one `RUNNING` run per job key |
| `audit_log` | Written by triggers; only changed columns |
| `mv_recon_daily_summary` | Materialized view, refreshed `CONCURRENTLY` (unique index) |
