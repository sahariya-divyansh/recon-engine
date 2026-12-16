package com.reconengine.payment.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Payment lifecycle. INITIATED: stored, not yet answered by the switch. PENDING: the switch did not give a
 * final answer (timeout, deemed). SUCCESS and FAILED are terminal: a late, contradicting message never
 * overwrites them; reconciliation flags the contradiction instead.
 */
public enum PaymentStatus {
    INITIATED,
    PENDING,
    SUCCESS,
    FAILED;

    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED;
    }

    /** States from which a transition into this state is legal. */
    public Set<PaymentStatus> legalPredecessors() {
        return switch (this) {
            case INITIATED -> EnumSet.noneOf(PaymentStatus.class);
            case PENDING -> EnumSet.of(INITIATED);
            case SUCCESS, FAILED -> EnumSet.of(INITIATED, PENDING);
        };
    }
}
