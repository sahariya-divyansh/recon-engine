package com.reconengine.refund.domain;

/**
 * PENDING: never sent. IN_FLIGHT: a worker holds the lease and may be talking to the bank right now.
 * RETRY_SCHEDULED: the bank definitively did not execute it, so resubmitting is safe. OUTCOME_UNKNOWN: the
 * bank may or may not have executed it (timeout, crash), so the next attempt must ask before resubmitting.
 * SUCCEEDED and DEAD are terminal; DEAD goes to a human.
 */
public enum RefundStatus {
    PENDING,
    IN_FLIGHT,
    RETRY_SCHEDULED,
    OUTCOME_UNKNOWN,
    SUCCEEDED,
    DEAD;

    /** Whether a worker claiming a refund in this state must check its status with the bank first. */
    public boolean requiresStatusCheck() {
        return this == OUTCOME_UNKNOWN || this == IN_FLIGHT;
    }
}
