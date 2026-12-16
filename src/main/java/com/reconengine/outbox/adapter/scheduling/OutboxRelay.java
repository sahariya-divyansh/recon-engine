package com.reconengine.outbox.adapter.scheduling;

import com.reconengine.outbox.application.OutboxDispatcher;
import com.reconengine.shared.security.CurrentActor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "recon.workers.enabled", havingValue = "true", matchIfMissing = true)
class OutboxRelay {

    private static final int BATCH = 200;

    private final OutboxDispatcher dispatcher;

    OutboxRelay(OutboxDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${recon.workers.outbox-interval:1s}")
    void run() {
        CurrentActor.runAs("outbox-relay", () -> {
            while (dispatcher.dispatchBatch(BATCH) == BATCH) {
                // a full batch means there may be more
            }
        });
    }
}
