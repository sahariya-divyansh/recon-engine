package com.reconengine.simulator.scenario;

/**
 * Real-world situations the generator can produce, with how often they occur (per 10,000 transactions)
 * and the outcome reconciliation must reach once the settlement window has passed.
 */
public enum Scenario {
    CLEAN_SUCCESS(8_600, "MATCHED"),
    SUCCESS_BANK_WITHOUT_RRN(300, "MATCHED"),
    CLEAN_FAILURE(500, "MATCHED_FAILED"),
    DEBITED_NOT_CONFIRMED(150, "DEBITED_NOT_CONFIRMED"),
    LATE_SUCCESS(100, "LATE_SUCCESS"),
    LATE_FAILURE(80, "LATE_FAILURE"),
    STUCK_PENDING(50, "STUCK_PENDING"),
    DUPLICATE_CREDIT(40, "DUPLICATE_CREDIT"),
    MISSING_IN_BANK(40, "MISSING_IN_BANK"),
    UNIDENTIFIED_CREDIT(40, "UNIDENTIFIED_CREDIT"),
    AMOUNT_MISMATCH(30, "AMOUNT_MISMATCH"),
    MISSING_IN_NPCI(30, "MISSING_IN_NPCI"),
    FALSE_SUCCESS(20, "FALSE_SUCCESS"),
    MISSING_IN_INTERNAL(20, "MISSING_IN_INTERNAL");

    private final int weight;
    private final String expectedOutcome;

    Scenario(int weight, String expectedOutcome) {
        this.weight = weight;
        this.expectedOutcome = expectedOutcome;
    }

    public int weight() {
        return weight;
    }

    public String expectedOutcome() {
        return expectedOutcome;
    }
}
