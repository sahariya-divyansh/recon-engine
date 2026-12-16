package com.reconengine.refund.domain;

import com.reconengine.shared.domain.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record Refund(
        UUID id,
        String refundRef,
        long breakId,
        String txnRef,
        String originalRrn,
        String payerVpa,
        Money amount,
        RefundStatus status,
        int attempts,
        Instant nextAttemptAt,
        String bankRefundId,
        String lastError,
        LocalDate tatDeadline,
        Instant createdAt,
        Instant completedAt) {

    /** The reference sent to the bank. Stable across attempts, derived from the break it settles. */
    public static String refundRefFor(long breakId) {
        return "RFND" + String.format("%012d", breakId);
    }
}
