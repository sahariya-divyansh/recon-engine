package com.reconengine.recon.adapter.scheduling;

import com.reconengine.recon.application.ReconRunService;
import com.reconengine.shared.domain.BusinessCalendar;
import com.reconengine.shared.error.ConflictException;
import com.reconengine.shared.security.CurrentActor;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Reconciles the previous business day on a schedule. Every instance may fire; the advisory lock picks one. */
@Component
@ConditionalOnProperty(name = "recon.workers.enabled", havingValue = "true", matchIfMissing = true)
class DailyReconScheduler {

    private static final Logger log = LoggerFactory.getLogger(DailyReconScheduler.class);

    private final ReconRunService runs;
    private final Clock clock;

    DailyReconScheduler(ReconRunService runs, Clock clock) {
        this.runs = runs;
        this.clock = clock;
    }

    @Scheduled(cron = "${recon.schedule.daily-run-cron:-}", zone = "Asia/Kolkata")
    void reconcileYesterday() {
        var yesterday = BusinessCalendar.businessDateOf(clock.instant()).minusDays(1);
        try {
            CurrentActor.runAs("daily-recon", () -> runs.run(yesterday));
        } catch (ConflictException e) {
            log.info("Skipping scheduled reconciliation for {}: {}", yesterday, e.getMessage());
        }
    }
}
