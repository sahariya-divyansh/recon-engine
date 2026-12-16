package com.reconengine.outbox.adapter.persistence;

import com.reconengine.outbox.application.OutboxEvent;
import com.reconengine.outbox.application.PublishedEvent;
import com.reconengine.outbox.application.port.OutboxStore;
import com.reconengine.shared.domain.UuidV7;
import com.reconengine.shared.persistence.Sql;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcOutboxStore implements OutboxStore {

    private final JdbcTemplate jdbcTemplate;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    JdbcOutboxStore(JdbcTemplate jdbcTemplate, JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public void append(Collection<OutboxEvent> events) {
        var now = Sql.ts(clock.instant());
        List<Object[]> rows = events.stream()
                .map(e -> new Object[] {
                    UuidV7.next(clock),
                    e.aggregateType(),
                    e.aggregateId(),
                    e.eventType(),
                    json.writeValueAsString(e.payload()),
                    now,
                    now
                })
                .toList();
        jdbcTemplate.batchUpdate("""
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, payload, created_at, next_attempt_at)
                VALUES (?, ?, ?, ?, ?::jsonb, ?, ?)
                """, rows);
    }

    @Override
    public List<PublishedEvent> claimDue(int limit) {
        return jdbc.sql("""
                        SELECT id, aggregate_type, aggregate_id, event_type, payload::text AS payload, created_at
                        FROM outbox_events
                        WHERE published_at IS NULL AND next_attempt_at <= ?
                        ORDER BY next_attempt_at, id
                        LIMIT ?
                        FOR UPDATE SKIP LOCKED
                        """)
                .params(Sql.ts(clock.instant()), limit)
                .query((rs, n) -> new PublishedEvent(
                        rs.getObject("id", UUID.class),
                        rs.getString("aggregate_type"),
                        rs.getString("aggregate_id"),
                        rs.getString("event_type"),
                        rs.getString("payload"),
                        Sql.instant(rs, "created_at")))
                .list();
    }

    @Override
    public void markPublished(UUID id) {
        jdbc.sql("UPDATE outbox_events SET published_at = ?, attempts = attempts + 1 WHERE id = ?")
                .params(Sql.ts(clock.instant()), id)
                .update();
    }

    @Override
    public void markFailed(UUID id, String error, Instant nextAttemptAt) {
        jdbc.sql("UPDATE outbox_events SET attempts = attempts + 1, last_error = ?, next_attempt_at = ? WHERE id = ?")
                .params(error, Sql.ts(nextAttemptAt), id)
                .update();
    }
}
