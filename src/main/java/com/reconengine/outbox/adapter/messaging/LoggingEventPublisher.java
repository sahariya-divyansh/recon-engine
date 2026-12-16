package com.reconengine.outbox.adapter.messaging;

import com.reconengine.outbox.application.PublishedEvent;
import com.reconengine.outbox.application.port.EventPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Default publisher: logs the event and re-publishes it to in-process listeners. A Kafka or webhook
 * publisher implements the same port without touching the outbox.
 */
@Component
class LoggingEventPublisher implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger("events");

    private final ApplicationEventPublisher applicationEvents;
    private final MeterRegistry meters;

    LoggingEventPublisher(ApplicationEventPublisher applicationEvents, MeterRegistry meters) {
        this.applicationEvents = applicationEvents;
        this.meters = meters;
    }

    @Override
    public void publish(PublishedEvent event) {
        log.info(
                "event id={} type={} aggregate={}:{} payload={}",
                event.id(),
                event.eventType(),
                event.aggregateType(),
                event.aggregateId(),
                event.payloadJson());
        applicationEvents.publishEvent(event);
        meters.counter("outbox.events.published", "type", event.eventType()).increment();
    }
}
