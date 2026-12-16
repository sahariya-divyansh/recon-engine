package com.reconengine.reporting.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Read-only reporting queries (the read side of a CQRS split: no domain objects, straight to SQL). */
public interface ReportQueries {

    record DailySummary(
            LocalDate businessDate, long totalGroups, long matched, long breaks, long open, BigDecimal matchRatePct) {}

    List<DailySummary> reconSummary(LocalDate from, LocalDate to);

    record BreakAging(
            String type,
            String severity,
            long total,
            long open,
            long openAmountPaise,
            long aged0to1Days,
            long aged2to3Days,
            long agedOver3Days) {}

    List<BreakAging> breakAging(LocalDate today);

    record RefundTat(
            long total,
            long succeeded,
            long dead,
            long inProgress,
            Double p50SecondsToExecute,
            Double p95SecondsToExecute,
            long tatBreaches,
            long compensationOwedPaise) {}

    RefundTat refundTat(LocalDate today, long compensationPerDayPaise);

    record NodalProof(
            long ledgerNodalBalancePaise,
            long bankCreditsReceivedPaise,
            long bankCreditsBookedPaise,
            long refundsExecutedPaise,
            long expectedNodalBalancePaise,
            long differencePaise) {}

    NodalProof nodalProof();

    record MerchantFees(
            String merchantId, long payments, long grossPaise, long mdrPaise, long gstPaise, long netPayablePaise) {}

    List<MerchantFees> merchantFees(LocalDate businessDate);
}
