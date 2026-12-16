package com.reconengine.recon.domain;

public enum BreakStatus {
    /** An automatic action is in progress (e.g. a refund is being executed). */
    AUTO_RESOLVING,
    AWAITING_REVIEW,
    /** A maker proposed a resolution; waiting for a checker. */
    PENDING_APPROVAL,
    RESOLVED
}
