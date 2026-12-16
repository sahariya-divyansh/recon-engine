package com.reconengine.outbox.application;

import java.util.Map;

/** An integration event to publish after the transaction that produced it commits. */
public record OutboxEvent(String aggregateType, String aggregateId, String eventType, Map<String, Object> payload) {}
