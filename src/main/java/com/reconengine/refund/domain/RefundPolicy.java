package com.reconengine.refund.domain;

import com.reconengine.shared.domain.Backoff;
import java.time.Instant;

/** Decides the next state of a refund from the bank's answer. Pure, so every branch is unit tested. */
public record RefundPolicy(int maxAttempts, Backoff backoff) {

    public record Decision(RefundStatus status, Instant nextAttemptAt, String bankRefundId, String error) {}

    public Decision decide(BankResult result, int attemptsSoFar, Instant now) {
        boolean exhausted = attemptsSoFar >= maxAttempts;
        Instant retryAt = now.plus(backoff.delayBefore(attemptsSoFar + 1));
        return switch (result) {
            case BankResult.Executed executed ->
                new Decision(RefundStatus.SUCCEEDED, null, executed.bankRefundId(), null);
            case BankResult.Rejected rejected
            when !rejected.retryable() || exhausted -> new Decision(RefundStatus.DEAD, null, null, rejected.reason());
            case BankResult.Rejected rejected ->
                new Decision(RefundStatus.RETRY_SCHEDULED, retryAt, null, rejected.reason());
            case BankResult.Unknown unknown
            when exhausted -> new Decision(RefundStatus.DEAD, null, null, "outcome still unknown: " + unknown.reason());
            case BankResult.Unknown unknown ->
                new Decision(RefundStatus.OUTCOME_UNKNOWN, retryAt, null, unknown.reason());
            case BankResult.NotFound notFound ->
                throw new IllegalArgumentException("NotFound is a lookup answer, not a final result");
        };
    }
}
