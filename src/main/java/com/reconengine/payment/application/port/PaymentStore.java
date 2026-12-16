package com.reconengine.payment.application.port;

import com.reconengine.payment.domain.Payment;
import com.reconengine.payment.domain.PaymentStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface PaymentStore {

    void insert(Payment payment, Instant firstStatusCheckAt);

    Optional<Payment> find(UUID id);

    Optional<Payment> findByMerchantOrder(String merchantId, String merchantOrderId);

    /**
     * Compare-and-set transition: succeeds only if the payment is currently in one of {@code from}. Returns
     * the updated payment, or empty if another writer got there first.
     */
    Optional<Payment> transition(
            UUID id,
            Set<PaymentStatus> from,
            PaymentStatus to,
            String rrn,
            String failureReason,
            Instant nextStatusCheckAt);

    /** Claims payments whose status check is due by pushing their next check to {@code leaseUntil}. */
    List<Payment> claimDueForStatusCheck(Instant now, Instant leaseUntil, int limit);

    void scheduleStatusCheck(UUID id, Instant nextCheckAt);
}
