# 0008: Range-partition recon_entries by business date

## Decision
`recon_entries` (one row per record from any source, the largest table) is `PARTITION BY RANGE
(business_date)` with monthly partitions created on demand by `ensure_recon_entries_partition()`, which is
idempotent and takes an advisory lock so concurrent ingestions cannot race.

## Consequences
- Old months are detached and archived with a metadata-only operation instead of a huge `DELETE`.
- Unique indexes on a partitioned table must include the partition key, so uniqueness is per business
  date (`(business_date, txn_ref)` and `(business_date, file_id, line_no)`). Cross-day uniqueness that
  matters (one group per transaction) lives on the unpartitioned `recon_groups` table.
- `payments` is deliberately *not* partitioned: it needs global uniqueness on `rrn` and on the merchant
  order id, which a partitioned table could only enforce per partition.
