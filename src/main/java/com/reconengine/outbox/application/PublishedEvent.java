package com.reconengine.outbox.application;

import java.time.Instant;
import java.util.UUID;

/** An event read back from the outbox for delivery. Consumers deduplicate on {@link #id()}. */
public record PublishedEvent(
        UUID id, String aggregateType, String aggregateId, String eventType, String payloadJson, Instant createdAt) {}
