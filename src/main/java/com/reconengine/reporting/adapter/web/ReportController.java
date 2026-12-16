package com.reconengine.reporting.adapter.web;

import com.reconengine.reporting.application.ReportQueries;
import com.reconengine.reporting.application.ReportQueries.BreakAging;
import com.reconengine.reporting.application.ReportQueries.DailySummary;
import com.reconengine.reporting.application.ReportQueries.MerchantFees;
import com.reconengine.reporting.application.ReportQueries.NodalProof;
import com.reconengine.reporting.application.ReportQueries.RefundTat;
import com.reconengine.shared.domain.BusinessCalendar;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reports")
class ReportController {

    /** RBI TAT framework: INR 100 per day of delay beyond the turnaround time. */
    private static final long COMPENSATION_PER_DAY_PAISE = 100_00;

    private final ReportQueries reports;
    private final Clock clock;

    ReportController(ReportQueries reports, Clock clock) {
        this.reports = reports;
        this.clock = clock;
    }

    @GetMapping("/recon-summary")
    List<DailySummary> reconSummary(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reports.reconSummary(from, to);
    }

    @GetMapping("/break-aging")
    List<BreakAging> breakAging() {
        return reports.breakAging(today());
    }

    @GetMapping("/refund-tat")
    RefundTat refundTat() {
        return reports.refundTat(today(), COMPENSATION_PER_DAY_PAISE);
    }

    /** Proves the ledger's nodal balance equals the bank credits booked minus refunds paid out. */
    @GetMapping("/nodal-proof")
    NodalProof nodalProof() {
        return reports.nodalProof();
    }

    @GetMapping("/merchant-fees")
    List<MerchantFees> merchantFees(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate businessDate) {
        return reports.merchantFees(businessDate);
    }

    private LocalDate today() {
        return BusinessCalendar.businessDateOf(clock.instant());
    }
}
