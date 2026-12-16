package com.reconengine.outbox.application.port;

import com.reconengine.outbox.application.PublishedEvent;

/** Delivery target for outbox events: a message broker, a webhook, or in-process listeners. */
public interface EventPublisher {

    void publish(PublishedEvent event);
}
