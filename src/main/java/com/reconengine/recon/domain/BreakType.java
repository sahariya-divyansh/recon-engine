package com.reconengine.recon.domain;

/**
 * Every way the three sources can disagree, with its default severity, resolution and regulatory
 * turnaround time (TAT) in days after the transaction date.
 *
 * <p>TATs follow the RBI circular on harmonisation of TAT for failed transactions (2019): a payer debited
 * for a merchant payment that was not confirmed must be refunded by T+5; other wrongful debits by T+1.
 * Beyond the TAT, compensation of INR 100 per day is payable to the customer.
 */
public enum BreakType {
    DEBITED_NOT_CONFIRMED(Severity.HIGH, ResolutionAction.AUTO_REFUND, 5),
    UNEXPECTED_CREDIT(Severity.HIGH, ResolutionAction.AUTO_REFUND, 1),
    DUPLICATE_CREDIT(Severity.HIGH, ResolutionAction.AUTO_REFUND, 1),
    LATE_SUCCESS(Severity.MEDIUM, ResolutionAction.AUTO_CONFIRM_PAYMENT, null),
    LATE_FAILURE(Severity.LOW, ResolutionAction.AUTO_FAIL_PAYMENT, null),
    STUCK_PENDING(Severity.LOW, ResolutionAction.AUTO_FAIL_PAYMENT, null),
    UNIDENTIFIED_CREDIT(Severity.HIGH, ResolutionAction.MANUAL_REVIEW, null),
    MISSING_IN_INTERNAL(Severity.CRITICAL, ResolutionAction.MANUAL_REVIEW, null),
    MISSING_IN_NPCI(Severity.HIGH, ResolutionAction.MANUAL_REVIEW, null),
    MISSING_IN_BANK(Severity.HIGH, ResolutionAction.MANUAL_REVIEW, null),
    AMOUNT_MISMATCH(Severity.HIGH, ResolutionAction.MANUAL_REVIEW, null),
    FALSE_SUCCESS(Severity.CRITICAL, ResolutionAction.MANUAL_REVIEW, null),
    STATUS_MISMATCH(Severity.HIGH, ResolutionAction.MANUAL_REVIEW, null),
    AMBIGUOUS(Severity.MEDIUM, ResolutionAction.MANUAL_REVIEW, null);

    private final Severity severity;
    private final ResolutionAction action;
    private final Integer tatDays;

    BreakType(Severity severity, ResolutionAction action, Integer tatDays) {
        this.severity = severity;
        this.action = action;
        this.tatDays = tatDays;
    }

    public Severity severity() {
        return severity;
    }

    public ResolutionAction action() {
        return action;
    }

    public Integer tatDays() {
        return tatDays;
    }
}
