package com.reconengine.payment.adapter.persistence;

import com.reconengine.payment.application.port.PaymentStore;
import com.reconengine.payment.domain.Payment;
import com.reconengine.payment.domain.PaymentStatus;
import com.reconengine.shared.domain.Money;
import com.reconengine.shared.persistence.Sql;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPaymentStore implements PaymentStore {

    private final JdbcClient jdbc;
    private final Clock clock;

    JdbcPaymentStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void insert(Payment p, Instant firstStatusCheckAt) {
        jdbc.sql("""
                        INSERT INTO payments (id, merchant_id, merchant_order_id, payer_vpa, amount_paise, status,
                                              business_date, next_status_check_at, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)
                .params(
                        p.id(),
                        p.merchantId(),
                        p.merchantOrderId(),
                        p.payerVpa(),
                        p.amount().paise(),
                        p.status().name(),
                        p.businessDate(),
                        Sql.ts(firstStatusCheckAt),
                        Sql.ts(p.createdAt()),
                        Sql.ts(p.updatedAt()))
                .update();
    }

    @Override
    public Optional<Payment> find(UUID id) {
        return jdbc.sql("SELECT * FROM payments WHERE id = ?")
                .param(id)
                .query(JdbcPaymentStore::map)
                .optional();
    }

    @Override
    public Optional<Payment> findByMerchantOrder(String merchantId, String merchantOrderId) {
        return jdbc.sql("SELECT * FROM payments WHERE merchant_id = ? AND merchant_order_id = ?")
                .params(merchantId, merchantOrderId)
                .query(JdbcPaymentStore::map)
                .optional();
    }

    @Override
    public Optional<Payment> transition(
            UUID id,
            Set<PaymentStatus> from,
            PaymentStatus to,
            String rrn,
            String failureReason,
            Instant nextStatusCheckAt) {
        if (from.isEmpty()) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        UPDATE payments
                        SET status = ?, rrn = coalesce(?, rrn), failure_reason = coalesce(?, failure_reason),
                            next_status_check_at = ?, version = version + 1, updated_at = ?
                        WHERE id = ? AND status = ANY (?)
                        RETURNING *
                        """)
                .params(
                        to.name(),
                        rrn,
                        failureReason,
                        Sql.ts(nextStatusCheckAt),
                        Sql.ts(clock.instant()),
                        id,
                        from.stream().map(Enum::name).toArray(String[]::new))
                .query(JdbcPaymentStore::map)
                .optional();
    }

    @Override
    public List<Payment> claimDueForStatusCheck(Instant now, Instant leaseUntil, int limit) {
        return jdbc.sql("""
                        UPDATE payments p
                        SET next_status_check_at = ?, status_check_attempts = p.status_check_attempts + 1
                        FROM (SELECT id FROM payments
                              WHERE status IN ('INITIATED', 'PENDING') AND next_status_check_at <= ?
                              ORDER BY next_status_check_at
                              LIMIT ?
                              FOR UPDATE SKIP LOCKED) due
                        WHERE p.id = due.id
                        RETURNING p.*
                        """)
                .params(Sql.ts(leaseUntil), Sql.ts(now), limit)
                .query(JdbcPaymentStore::map)
                .list();
    }

    @Override
    public void scheduleStatusCheck(UUID id, Instant nextCheckAt) {
        jdbc.sql("""
                        UPDATE payments SET next_status_check_at = ?
                        WHERE id = ? AND status IN ('INITIATED', 'PENDING')
                        """).params(Sql.ts(nextCheckAt), id).update();
    }

    static Payment map(ResultSet rs, int rowNum) throws SQLException {
        return new Payment(
                rs.getObject("id", UUID.class),
                rs.getString("merchant_id"),
                rs.getString("merchant_order_id"),
                rs.getString("payer_vpa"),
                Money.ofPaise(rs.getLong("amount_paise")),
                PaymentStatus.valueOf(rs.getString("status")),
                rs.getString("rrn"),
                rs.getString("failure_reason"),
                rs.getObject("business_date", java.time.LocalDate.class),
                rs.getInt("status_check_attempts"),
                Sql.instant(rs, "created_at"),
                Sql.instant(rs, "updated_at"));
    }
}
