package com.reconengine.refund.adapter.scheduling;

import com.reconengine.refund.application.RefundService;
import com.reconengine.shared.security.CurrentActor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "recon.workers.enabled", havingValue = "true", matchIfMissing = true)
class RefundWorker {

    private final RefundService refunds;

    RefundWorker(RefundService refunds) {
        this.refunds = refunds;
    }

    @Scheduled(fixedDelayString = "${recon.workers.refund-interval:2s}")
    void run() {
        CurrentActor.runAs("refund-worker", () -> {
            // Drain the queue, one batch at a time, while there is work.
            while (refunds.processDue() > 0) {
                // keep draining while there is due work
            }
        });
    }
}
