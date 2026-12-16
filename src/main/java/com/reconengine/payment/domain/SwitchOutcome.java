package com.reconengine.payment.domain;

/** What the UPI switch told us about a payment. */
public sealed interface SwitchOutcome {

    record Succeeded(String rrn) implements SwitchOutcome {}

    record Failed(String rrn, String reason) implements SwitchOutcome {}

    /** No final answer: a timeout, a deemed-approved response, or a status check that found nothing yet. */
    record Pending(String reason) implements SwitchOutcome {}

    default PaymentStatus targetStatus() {
        return switch (this) {
            case Succeeded s -> PaymentStatus.SUCCESS;
            case Failed f -> PaymentStatus.FAILED;
            case Pending p -> PaymentStatus.PENDING;
        };
    }
}
