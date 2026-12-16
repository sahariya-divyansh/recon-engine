package com.reconengine.outbox.application;

import com.reconengine.outbox.application.port.EventPublisher;
import com.reconengine.outbox.application.port.OutboxStore;
import com.reconengine.shared.domain.Backoff;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers outbox events at least once. Several dispatcher instances can run side by side: each claims a
 * batch with {@code FOR UPDATE SKIP LOCKED}, so they never deliver the same event concurrently.
 */
@Service
public class OutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);
    private static final Backoff BACKOFF = new Backoff(Duration.ofSeconds(1), Duration.ofMinutes(10));

    private final OutboxStore store;
    private final EventPublisher publisher;
    private final TransactionTemplate tx;
    private final Clock clock;

    public OutboxDispatcher(OutboxStore store, EventPublisher publisher, TransactionTemplate tx, Clock clock) {
        this.store = store;
        this.publisher = publisher;
        this.tx = tx;
        this.clock = clock;
    }

    /** Returns the number of events processed in this batch. */
    public int dispatchBatch(int limit) {
        Integer processed = tx.execute(status -> {
            var events = store.claimDue(limit);
            for (PublishedEvent event : events) {
                try {
                    publisher.publish(event);
                    store.markPublished(event.id());
                } catch (RuntimeException e) {
                    log.warn("Publishing event {} ({}) failed", event.id(), event.eventType(), e);
                    store.markFailed(event.id(), e.getMessage(), clock.instant().plus(BACKOFF.delayBefore(2)));
                }
            }
            return events.size();
        });
        return processed == null ? 0 : processed;
    }
}
