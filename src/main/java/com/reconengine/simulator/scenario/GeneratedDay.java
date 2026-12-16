package com.reconengine.simulator.scenario;

import com.reconengine.ingestion.application.IngestionReport;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * A generated business day. {@code expectedOutcomes} is the ground truth: for every transaction reference,
 * the outcome reconciliation must reach. Orphan bank credits have no reference and are counted instead.
 */
public record GeneratedDay(
        LocalDate businessDate,
        int transactions,
        Map<Scenario, Integer> scenarioCounts,
        Map<String, String> expectedOutcomes,
        int expectedUnidentifiedCredits,
        String npciFile,
        String bankFile,
        List<IngestionReport> ingestion) {

    /** The summary returned by the API, without the per-transaction ground truth. */
    public GeneratedDay withoutGroundTruth() {
        return new GeneratedDay(
                businessDate,
                transactions,
                scenarioCounts,
                Map.of(),
                expectedUnidentifiedCredits,
                npciFile,
                bankFile,
                ingestion);
    }
}
