package com.reconengine.outbox.application.port;

import com.reconengine.outbox.application.OutboxEvent;
import com.reconengine.outbox.application.PublishedEvent;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface OutboxStore {

    /** Must be called inside the transaction that made the state change. */
    void append(Collection<OutboxEvent> events);

    /** Locks up to {@code limit} due events, skipping rows locked by other dispatchers. */
    List<PublishedEvent> claimDue(int limit);

    void markPublished(UUID id);

    void markFailed(UUID id, String error, Instant nextAttemptAt);
}
