package com.reconengine.refund.adapter.persistence;

import com.reconengine.refund.application.port.RefundStore;
import com.reconengine.refund.domain.Refund;
import com.reconengine.refund.domain.RefundStatus;
import com.reconengine.shared.domain.Money;
import com.reconengine.shared.persistence.Sql;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcRefundStore implements RefundStore {

    private final JdbcClient jdbc;
    private final Clock clock;

    JdbcRefundStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public Refund insertIfAbsent(Refund r) {
        jdbc.sql("""
                        INSERT INTO refunds (id, refund_ref, break_id, txn_ref, original_rrn, payer_vpa, amount_paise,
                                             status, next_attempt_at, tat_deadline, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (break_id) DO NOTHING
                        """)
                .params(
                        r.id(),
                        r.refundRef(),
                        r.breakId(),
                        r.txnRef(),
                        r.originalRrn(),
                        r.payerVpa(),
                        r.amount().paise(),
                        r.status().name(),
                        Sql.ts(r.nextAttemptAt()),
                        r.tatDeadline(),
                        Sql.ts(r.createdAt()),
                        Sql.ts(r.createdAt()))
                .update();
        return jdbc.sql("SELECT * FROM refunds WHERE break_id = ?")
                .param(r.breakId())
                .query(JdbcRefundStore::map)
                .single();
    }

    @Override
    public Optional<Refund> find(UUID id) {
        return jdbc.sql("SELECT * FROM refunds WHERE id = ?")
                .param(id)
                .query(JdbcRefundStore::map)
                .optional();
    }

    @Override
    public List<Refund> list(RefundStatus status, UUID after, int limit) {
        return jdbc.sql("""
                        SELECT * FROM refunds
                        WHERE (?::text IS NULL OR status = ?) AND (?::uuid IS NULL OR id > ?)
                        ORDER BY id
                        LIMIT ?
                        """)
                .params(
                        status == null ? null : status.name(),
                        status == null ? null : status.name(),
                        after,
                        after,
                        limit)
                .query(JdbcRefundStore::map)
                .list();
    }

    @Override
    public List<Claim> claimDue(Instant now, Instant leaseUntil, int limit) {
        return jdbc.sql("""
                        WITH due AS (
                            SELECT id, status
                            FROM refunds
                            WHERE (status IN ('PENDING', 'RETRY_SCHEDULED', 'OUTCOME_UNKNOWN') AND next_attempt_at <= :now)
                               OR (status = 'IN_FLIGHT' AND lease_until < :now)
                            ORDER BY next_attempt_at
                            LIMIT :limit
                            FOR UPDATE SKIP LOCKED
                        )
                        UPDATE refunds r
                        SET status      = 'IN_FLIGHT',
                            lease_until = :leaseUntil,
                            lease_token = gen_random_uuid(),
                            attempts    = r.attempts + 1,
                            updated_at  = :now
                        FROM due
                        WHERE r.id = due.id
                        RETURNING r.*, due.status AS previous_status
                        """)
                .param("now", Sql.ts(now))
                .param("leaseUntil", Sql.ts(leaseUntil))
                .param("limit", limit)
                .query((rs, n) -> new Claim(
                        map(rs, n),
                        RefundStatus.valueOf(rs.getString("previous_status")),
                        rs.getObject("lease_token", UUID.class)))
                .list();
    }

    @Override
    public Optional<Refund> release(
            UUID id,
            UUID leaseToken,
            RefundStatus status,
            Instant nextAttemptAt,
            String bankRefundId,
            String error,
            Instant completedAt) {
        return jdbc.sql("""
                        UPDATE refunds
                        SET status          = ?,
                            next_attempt_at = coalesce(?, next_attempt_at),
                            lease_until     = NULL,
                            lease_token     = NULL,
                            bank_refund_id  = coalesce(?, bank_refund_id),
                            last_error      = ?,
                            completed_at    = ?,
                            updated_at      = ?
                        WHERE id = ? AND lease_token = ?
                        RETURNING *
                        """)
                .params(
                        status.name(),
                        Sql.ts(nextAttemptAt),
                        bankRefundId,
                        error,
                        Sql.ts(completedAt),
                        Sql.ts(clock.instant()),
                        id,
                        leaseToken)
                .query(JdbcRefundStore::map)
                .optional();
    }

    @Override
    public boolean revive(UUID id, Instant nextAttemptAt) {
        return jdbc.sql("""
                                UPDATE refunds
                                SET status = 'OUTCOME_UNKNOWN', attempts = 0, next_attempt_at = ?, updated_at = ?
                                WHERE id = ? AND status = 'DEAD'
                                """)
                        .params(Sql.ts(nextAttemptAt), Sql.ts(clock.instant()), id)
                        .update()
                == 1;
    }

    private static Refund map(ResultSet rs, int rowNum) throws SQLException {
        return new Refund(
                rs.getObject("id", UUID.class),
                rs.getString("refund_ref"),
                rs.getLong("break_id"),
                rs.getString("txn_ref"),
                rs.getString("original_rrn"),
                rs.getString("payer_vpa"),
                Money.ofPaise(rs.getLong("amount_paise")),
                RefundStatus.valueOf(rs.getString("status")),
                rs.getInt("attempts"),
                Sql.instant(rs, "next_attempt_at"),
                rs.getString("bank_refund_id"),
                rs.getString("last_error"),
                rs.getObject("tat_deadline", LocalDate.class),
                Sql.instant(rs, "created_at"),
                Sql.instant(rs, "completed_at"));
    }
}
