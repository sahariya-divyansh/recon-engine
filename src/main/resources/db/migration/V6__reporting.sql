-- Daily reconciliation summary. Materialized because it scans every group of a day; refreshed
-- CONCURRENTLY after each recon run, which needs the unique index below and never blocks readers.
CREATE MATERIALIZED VIEW mv_recon_daily_summary AS
SELECT g.business_date,
       count(*)                                     AS total_groups,
       count(*) FILTER (WHERE g.status = 'MATCHED') AS matched_groups,
       count(*) FILTER (WHERE g.status = 'BREAK')   AS break_groups,
       count(*) FILTER (WHERE g.status = 'OPEN')    AS open_groups,
       round(100.0 * count(*) FILTER (WHERE g.status = 'MATCHED') / nullif(count(*), 0), 3)
                                                    AS match_rate_pct
FROM recon_groups g
GROUP BY g.business_date;

CREATE UNIQUE INDEX mv_recon_daily_summary_pk ON mv_recon_daily_summary (business_date);
