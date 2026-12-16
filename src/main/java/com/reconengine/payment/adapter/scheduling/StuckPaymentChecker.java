package com.reconengine.payment.adapter.scheduling;

import com.reconengine.payment.application.PaymentService;
import com.reconengine.shared.security.CurrentActor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Resolves payments the switch never answered, without waiting for the next day's files. */
@Component
@ConditionalOnProperty(name = "recon.workers.enabled", havingValue = "true", matchIfMissing = true)
class StuckPaymentChecker {

    private final PaymentService payments;

    StuckPaymentChecker(PaymentService payments) {
        this.payments = payments;
    }

    @Scheduled(fixedDelayString = "${recon.workers.status-check-interval:5s}")
    void run() {
        CurrentActor.runAs("status-checker", () -> {
            while (payments.checkStuckPayments() > 0) {
                // keep draining while there is due work
            }
        });
    }
}
