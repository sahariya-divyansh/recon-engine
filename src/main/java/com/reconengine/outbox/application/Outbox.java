package com.reconengine.outbox.application;

import com.reconengine.outbox.application.port.OutboxStore;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional outbox. Writing the event in the same transaction as the state change removes the
 * dual-write problem: either both are committed or neither is, and a separate dispatcher delivers the event
 * at least once.
 */
@Service
public class Outbox {

    private final OutboxStore store;

    public Outbox(OutboxStore store) {
        this.store = store;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(OutboxEvent event) {
        store.append(List.of(event));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void appendAll(Collection<OutboxEvent> events) {
        if (!events.isEmpty()) {
            store.append(events);
        }
    }
}
