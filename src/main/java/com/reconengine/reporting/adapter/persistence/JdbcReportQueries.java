package com.reconengine.reporting.adapter.persistence;

import com.reconengine.reporting.application.ReportQueries;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcReportQueries implements ReportQueries {

    private final JdbcClient jdbc;

    JdbcReportQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<DailySummary> reconSummary(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        SELECT business_date, total_groups, matched_groups, break_groups, open_groups, match_rate_pct
                        FROM mv_recon_daily_summary
                        WHERE business_date BETWEEN ? AND ?
                        ORDER BY business_date
                        """)
                .params(from, to)
                .query((rs, n) -> new DailySummary(
                        rs.getObject("business_date", LocalDate.class),
                        rs.getLong("total_groups"),
                        rs.getLong("matched_groups"),
                        rs.getLong("break_groups"),
                        rs.getLong("open_groups"),
                        rs.getBigDecimal("match_rate_pct")))
                .list();
    }

    @Override
    public List<BreakAging> breakAging(LocalDate today) {
        return jdbc.sql("""
                        SELECT type, severity,
                               count(*)                                                           AS total,
                               count(*) FILTER (WHERE status <> 'RESOLVED')                       AS open,
                               coalesce(sum(amount_paise) FILTER (WHERE status <> 'RESOLVED'), 0) AS open_amount,
                               count(*) FILTER (WHERE status <> 'RESOLVED' AND :today - business_date <= 1)          AS aged_0_1,
                               count(*) FILTER (WHERE status <> 'RESOLVED' AND :today - business_date BETWEEN 2 AND 3) AS aged_2_3,
                               count(*) FILTER (WHERE status <> 'RESOLVED' AND :today - business_date > 3)           AS aged_over_3
                        FROM breaks
                        GROUP BY type, severity
                        ORDER BY open DESC, type
                        """)
                .param("today", today)
                .query((rs, n) -> new BreakAging(
                        rs.getString("type"),
                        rs.getString("severity"),
                        rs.getLong("total"),
                        rs.getLong("open"),
                        rs.getLong("open_amount"),
                        rs.getLong("aged_0_1"),
                        rs.getLong("aged_2_3"),
                        rs.getLong("aged_over_3")))
                .list();
    }

    @Override
    public RefundTat refundTat(LocalDate today, long compensationPerDayPaise) {
        return jdbc.sql("""
                        WITH r AS (
                            SELECT status, created_at, completed_at,
                                   coalesce((completed_at AT TIME ZONE 'Asia/Kolkata')::date, :today) - tat_deadline AS days_late
                            FROM refunds
                        )
                        SELECT count(*)                                                AS total,
                               count(*) FILTER (WHERE status = 'SUCCEEDED')            AS succeeded,
                               count(*) FILTER (WHERE status = 'DEAD')                 AS dead,
                               count(*) FILTER (WHERE status NOT IN ('SUCCEEDED', 'DEAD')) AS in_progress,
                               percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(EPOCH FROM completed_at - created_at))
                                   FILTER (WHERE completed_at IS NOT NULL)            AS p50,
                               percentile_cont(0.95) WITHIN GROUP (ORDER BY extract(EPOCH FROM completed_at - created_at))
                                   FILTER (WHERE completed_at IS NOT NULL)            AS p95,
                               count(*) FILTER (WHERE days_late > 0)                   AS breaches,
                               coalesce(sum(greatest(days_late, 0)), 0) * :perDay      AS compensation
                        FROM r
                        """)
                .param("today", today)
                .param("perDay", compensationPerDayPaise)
                .query((rs, n) -> new RefundTat(
                        rs.getLong("total"),
                        rs.getLong("succeeded"),
                        rs.getLong("dead"),
                        rs.getLong("in_progress"),
                        (Double) rs.getObject("p50"),
                        (Double) rs.getObject("p95"),
                        rs.getLong("breaches"),
                        rs.getLong("compensation")))
                .single();
    }

    @Override
    public NodalProof nodalProof() {
        return jdbc.sql("""
                        SELECT (SELECT coalesce(sum(balance_paise), 0) FROM account_balances WHERE account_code = 'NODAL_BANK')
                                   AS ledger,
                               (SELECT coalesce(sum(amount_paise), 0) FROM recon_entries WHERE source = 'BANK')
                                   AS received,
                               (SELECT coalesce(sum(booked_settle_paise + booked_refund_paise + booked_suspense_paise), 0)
                                FROM recon_groups)
                                   AS booked,
                               (SELECT coalesce(sum(amount_paise), 0) FROM refunds WHERE status = 'SUCCEEDED')
                                   AS refunded
                        """)
                .query((rs, n) -> {
                    long ledger = rs.getLong("ledger");
                    long booked = rs.getLong("booked");
                    long refunded = rs.getLong("refunded");
                    long expected = booked - refunded;
                    return new NodalProof(
                            ledger, rs.getLong("received"), booked, refunded, expected, ledger - expected);
                })
                .single();
    }

    @Override
    public List<MerchantFees> merchantFees(LocalDate businessDate) {
        return jdbc.sql("""
                        SELECT p.merchant_id,
                               count(DISTINCT p.id)                                                             AS payments,
                               sum(po.amount_paise) FILTER (WHERE po.account_code = 'SETTLEMENT_RECEIVABLE')    AS gross,
                               -coalesce(sum(po.amount_paise) FILTER (WHERE po.account_code = 'MDR_INCOME'), 0)  AS mdr,
                               -coalesce(sum(po.amount_paise) FILTER (WHERE po.account_code = 'GST_PAYABLE'), 0) AS gst,
                               -sum(po.amount_paise) FILTER (WHERE po.account_code LIKE 'MERCHANT_PAYABLE:%')    AS net
                        FROM payments p
                        JOIN journal_entries je ON je.idempotency_key = 'payment-success:' || p.id
                        JOIN postings po ON po.journal_entry_id = je.id
                        WHERE p.business_date = ?
                        GROUP BY p.merchant_id
                        ORDER BY p.merchant_id
                        """)
                .param(businessDate)
                .query((rs, n) -> new MerchantFees(
                        rs.getString("merchant_id"),
                        rs.getLong("payments"),
                        rs.getLong("gross"),
                        rs.getLong("mdr"),
                        rs.getLong("gst"),
                        rs.getLong("net")))
                .list();
    }
}
