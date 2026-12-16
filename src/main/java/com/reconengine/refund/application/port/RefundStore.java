package com.reconengine.refund.application.port;

import com.reconengine.refund.domain.Refund;
import com.reconengine.refund.domain.RefundStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefundStore {

    /** Inserts unless a refund already exists for the break; returns the refund either way. */
    Refund insertIfAbsent(Refund refund);

    Optional<Refund> find(UUID id);

    List<Refund> list(RefundStatus status, UUID after, int limit);

    /** A refund claimed by a worker: the lease token fences every later write. */
    record Claim(Refund refund, RefundStatus previousStatus, UUID leaseToken) {}

    List<Claim> claimDue(Instant now, Instant leaseUntil, int limit);

    /** Fenced update: applies only if the caller still holds the lease. */
    Optional<Refund> release(
            UUID id,
            UUID leaseToken,
            RefundStatus status,
            Instant nextAttemptAt,
            String bankRefundId,
            String error,
            Instant completedAt);

    boolean revive(UUID id, Instant nextAttemptAt);
}
