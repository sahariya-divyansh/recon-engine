package com.reconengine.recon.adapter.persistence;

import com.reconengine.recon.application.port.ReconStore;
import com.reconengine.recon.domain.GroupSnapshot;
import com.reconengine.recon.domain.Leg;
import com.reconengine.recon.domain.MoneyMovement;
import com.reconengine.recon.domain.Source;
import com.reconengine.shared.persistence.Sql;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The matching engine's SQL. Every step is one statement that works on the whole day at once, so the
 * database can use hash joins and indexes instead of the application looping row by row (N+1 queries).
 * Partial indexes on {@code group_id IS NULL} keep each step proportional to the unmatched rows only.
 */
@Repository
class JdbcReconStore implements ReconStore {

    private static final String INTERNAL_STATUS = "CASE WHEN p.status = 'INITIATED' THEN 'PENDING' ELSE p.status END";

    private final JdbcTemplate jdbc;

    JdbcReconStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public int extractInternal(LocalDate from, LocalDate to) {
        for (LocalDate month = from.withDayOfMonth(1); !month.isAfter(to); month = month.plusMonths(1)) {
            jdbc.queryForObject("SELECT ensure_recon_entries_partition(?)", String.class, month);
        }
        int snapshot = jdbc.update("""
                INSERT INTO recon_entries (business_date, source, txn_ref, rrn, amount_paise, payer_vpa, status, txn_at)
                SELECT p.business_date, 'INTERNAL', p.id::text, p.rrn, p.amount_paise, p.payer_vpa, %s, p.created_at
                FROM payments p
                WHERE p.business_date BETWEEN ? AND ?
                ON CONFLICT (business_date, txn_ref) WHERE source = 'INTERNAL'
                    DO UPDATE SET status = excluded.status, rrn = excluded.rrn
                    WHERE recon_entries.status IS DISTINCT FROM excluded.status
                       OR recon_entries.rrn IS DISTINCT FROM excluded.rrn
                """.formatted(INTERNAL_STATUS), from, to);
        // Payments from earlier days whose group is still open may have moved on since (e.g. a late callback).
        int refreshed = jdbc.update("""
                UPDATE recon_entries e
                SET status = %1$s, rrn = p.rrn
                FROM recon_groups g, payments p
                WHERE g.status = 'OPEN'
                  AND e.group_id = g.id
                  AND e.source = 'INTERNAL'
                  AND p.id = e.txn_ref::uuid
                  AND (e.status IS DISTINCT FROM %1$s OR e.rrn IS DISTINCT FROM p.rrn)
                """.formatted(INTERNAL_STATUS));
        return snapshot + refreshed;
    }

    @Override
    public int groupByTxnRef(LocalDate upTo) {
        jdbc.update("""
                INSERT INTO recon_groups (txn_ref, business_date)
                SELECT txn_ref, min(business_date)
                FROM recon_entries
                WHERE group_id IS NULL AND source <> 'BANK' AND business_date <= ?
                GROUP BY txn_ref
                ON CONFLICT (txn_ref) DO NOTHING
                """, upTo);
        return count("""
                WITH linked AS (
                    UPDATE recon_entries e
                    SET group_id = g.id, match_method = 'TXN_REF'
                    FROM recon_groups g
                    WHERE e.group_id IS NULL AND e.source <> 'BANK' AND e.business_date <= ?
                      AND g.txn_ref = e.txn_ref
                    RETURNING e.group_id
                ), %s
                SELECT count(*) FROM linked
                """.formatted(REOPEN_MATCHED), upTo);
    }

    /** A new leg arriving for an already matched group (e.g. a duplicate credit) re-opens it for evaluation. */
    private static final String REOPEN_MATCHED = """
            reopened AS (
                UPDATE recon_groups SET status = 'OPEN', outcome = NULL
                WHERE status = 'MATCHED' AND id IN (SELECT group_id FROM linked)
                RETURNING id
            )
            """;

    @Override
    public int assignGroupRrns() {
        return jdbc.update("""
                UPDATE recon_groups g
                SET rrn = source_rrn.rrn
                FROM (SELECT DISTINCT ON (e.group_id) e.group_id, e.rrn
                      FROM recon_groups og
                      JOIN recon_entries e ON e.group_id = og.id
                      WHERE og.status = 'OPEN' AND og.rrn IS NULL AND e.rrn IS NOT NULL AND e.source <> 'BANK'
                      ORDER BY e.group_id, (e.source = 'NPCI') DESC) source_rrn
                WHERE g.id = source_rrn.group_id
                """);
    }

    @Override
    public int linkBankCreditsByRrn(LocalDate upTo) {
        return count("""
                WITH candidates AS (
                    SELECT DISTINCT ON (e.business_date, e.id) e.business_date, e.id, g.id AS group_id
                    FROM recon_entries e
                    JOIN recon_groups g ON g.rrn = e.rrn
                    WHERE e.group_id IS NULL AND e.source = 'BANK' AND e.business_date <= ?
                    ORDER BY e.business_date, e.id, g.id
                ), linked AS (
                    UPDATE recon_entries e
                    SET group_id = c.group_id, match_method = 'RRN'
                    FROM candidates c
                    WHERE e.business_date = c.business_date AND e.id = c.id
                    RETURNING e.group_id
                ), %s
                SELECT count(*) FROM linked
                """.formatted(REOPEN_MATCHED), upTo);
    }

    @Override
    public int linkBankCreditsFuzzy(LocalDate upTo, Duration window) {
        // A pair is linked only if each is the other's unique closest candidate ("mutual best match").
        // Anything ambiguous stays unmatched and surfaces as a break for a human, never as a guess.
        return jdbc.update("""
                WITH bank AS (
                    SELECT business_date, id, amount_paise, payer_vpa, txn_at
                    FROM recon_entries
                    WHERE group_id IS NULL AND source = 'BANK' AND rrn IS NULL AND payer_vpa IS NOT NULL
                      AND business_date <= ?
                ), candidates AS (
                    SELECT b.business_date AS bank_date, b.id AS bank_id, n.group_id,
                           abs(extract(EPOCH FROM b.txn_at - n.txn_at)) AS gap
                    FROM bank b
                    JOIN recon_entries n
                      ON n.source = 'NPCI'
                     AND n.payer_vpa = b.payer_vpa
                     AND n.amount_paise = b.amount_paise
                     AND n.txn_at BETWEEN b.txn_at - make_interval(secs => ?) AND b.txn_at + make_interval(secs => ?)
                     AND n.status IN ('SUCCESS', 'DEEMED')
                    JOIN recon_groups g ON g.id = n.group_id AND g.status = 'OPEN'
                    WHERE NOT EXISTS (SELECT 1 FROM recon_entries x WHERE x.group_id = n.group_id AND x.source = 'BANK')
                ), ranked AS (
                    SELECT c.*,
                           row_number() OVER (PARTITION BY bank_id ORDER BY gap, group_id) AS bank_rank,
                           row_number() OVER (PARTITION BY group_id ORDER BY gap, bank_id) AS group_rank,
                           count(*) OVER (PARTITION BY bank_id, gap)                         AS bank_ties,
                           count(*) OVER (PARTITION BY group_id, gap)                        AS group_ties
                    FROM candidates c
                )
                UPDATE recon_entries e
                SET group_id = r.group_id, match_method = 'FUZZY'
                FROM ranked r
                WHERE r.bank_rank = 1 AND r.group_rank = 1 AND r.bank_ties = 1 AND r.group_ties = 1
                  AND e.business_date = r.bank_date AND e.id = r.bank_id
                """, upTo, window.toSeconds(), window.toSeconds());
    }

    @Override
    public int createOrphanGroups(LocalDate cutoff) {
        return jdbc.update("""
                WITH orphans AS (
                    SELECT business_date, id, rrn
                    FROM recon_entries
                    WHERE group_id IS NULL AND source = 'BANK' AND business_date <= ?
                ), created AS (
                    INSERT INTO recon_groups (txn_ref, rrn, business_date)
                    SELECT 'BANK-LINE:' || id, rrn, business_date FROM orphans
                    ON CONFLICT (txn_ref) DO NOTHING
                    RETURNING id, txn_ref
                )
                UPDATE recon_entries e
                SET group_id = c.id, match_method = 'ORPHAN'
                FROM created c
                JOIN orphans o ON c.txn_ref = 'BANK-LINE:' || o.id
                WHERE e.business_date = o.business_date AND e.id = o.id
                """, cutoff);
    }

    @Override
    public List<Long> openGroupIds(LocalDate upTo, long afterId, int limit) {
        return jdbc.queryForList("""
                SELECT id FROM recon_groups
                WHERE status = 'OPEN' AND business_date <= ? AND id > ?
                ORDER BY id
                LIMIT ?
                """, Long.class, upTo, afterId, limit);
    }

    @Override
    public List<GroupSnapshot> loadSnapshots(List<Long> groupIds) {
        Map<Long, SnapshotBuilder> builders = new LinkedHashMap<>();
        jdbc.query(
                """
                SELECT g.id AS group_id, g.txn_ref, g.business_date,
                       g.booked_settle_paise, g.booked_refund_paise, g.booked_suspense_paise,
                       e.id AS entry_id, e.source, e.amount_paise, e.status, e.rrn, e.payer_vpa, e.txn_at
                FROM recon_groups g
                LEFT JOIN recon_entries e ON e.group_id = g.id
                WHERE g.id = ANY (?)
                ORDER BY g.id, e.txn_at, e.id
                """,
                rs -> {
                    long groupId = rs.getLong("group_id");
                    SnapshotBuilder builder = builders.get(groupId);
                    if (builder == null) {
                        builder = new SnapshotBuilder(
                                groupId,
                                rs.getString("txn_ref"),
                                rs.getObject("business_date", LocalDate.class),
                                new MoneyMovement(
                                        rs.getLong("booked_settle_paise"),
                                        rs.getLong("booked_refund_paise"),
                                        rs.getLong("booked_suspense_paise")));
                        builders.put(groupId, builder);
                    }
                    String source = rs.getString("source");
                    if (source != null) {
                        builder.add(new Leg(
                                rs.getLong("entry_id"),
                                Source.valueOf(source),
                                rs.getLong("amount_paise"),
                                rs.getString("status"),
                                rs.getString("rrn"),
                                rs.getString("payer_vpa"),
                                Sql.instant(rs, "txn_at")));
                    }
                },
                (Object) groupIds.stream().mapToLong(Long::longValue).toArray());
        return builders.values().stream().map(SnapshotBuilder::build).toList();
    }

    @Override
    public void updateGroups(List<GroupUpdate> updates) {
        if (updates.isEmpty()) {
            return;
        }
        int n = updates.size();
        long[] ids = new long[n];
        String[] statuses = new String[n];
        String[] outcomes = new String[n];
        long[] settle = new long[n];
        long[] refund = new long[n];
        long[] suspense = new long[n];
        for (int i = 0; i < n; i++) {
            GroupUpdate u = updates.get(i);
            ids[i] = u.groupId();
            statuses[i] = u.status();
            outcomes[i] = u.outcome();
            settle[i] = u.booked().settlePaise();
            refund[i] = u.booked().refundPayablePaise();
            suspense[i] = u.booked().suspensePaise();
        }
        jdbc.update("""
                UPDATE recon_groups g
                SET status = u.status, outcome = u.outcome, evaluated_at = now(),
                    booked_settle_paise = u.settle, booked_refund_paise = u.refund, booked_suspense_paise = u.suspense
                FROM unnest(?::bigint[], ?::text[], ?::text[], ?::bigint[], ?::bigint[], ?::bigint[])
                         AS u(id, status, outcome, settle, refund, suspense)
                WHERE g.id = u.id
                """, ids, statuses, outcomes, settle, refund, suspense);
    }

    @Override
    public void refreshDailySummary() {
        // CONCURRENTLY: readers of the report are never blocked while it refreshes.
        jdbc.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY mv_recon_daily_summary");
    }

    private int count(String sql, Object... args) {
        Long result = jdbc.queryForObject(sql, Long.class, args);
        return result == null ? 0 : result.intValue();
    }

    private static final class SnapshotBuilder {

        private final long groupId;
        private final String txnRef;
        private final LocalDate businessDate;
        private final MoneyMovement booked;
        private Leg internal;
        private Leg npci;
        private final List<Leg> bank = new ArrayList<>();

        SnapshotBuilder(long groupId, String txnRef, LocalDate businessDate, MoneyMovement booked) {
            this.groupId = groupId;
            this.txnRef = txnRef;
            this.businessDate = businessDate;
            this.booked = booked;
        }

        void add(Leg leg) {
            switch (leg.source()) {
                case INTERNAL -> internal = internal == null ? leg : internal;
                case NPCI -> npci = npci == null ? leg : npci;
                case BANK -> bank.add(leg);
            }
        }

        GroupSnapshot build() {
            return new GroupSnapshot(
                    groupId,
                    txnRef,
                    businessDate,
                    Optional.ofNullable(internal),
                    Optional.ofNullable(npci),
                    bank,
                    booked);
        }
    }
}
