package com.reconengine.shared.idempotency;

import com.reconengine.shared.error.BusinessRuleException;
import com.reconengine.shared.error.ConflictException;
import com.reconengine.shared.persistence.Sql;
import java.time.Clock;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Makes a request safe to retry: the first request with a key runs, later requests with the same key and
 * the same body get the stored response, and a reused key with a different body is rejected.
 *
 * <p>Concurrency: the claim is an {@code INSERT ... ON CONFLICT DO NOTHING}, so of two simultaneous
 * requests exactly one wins; the loser sees IN_PROGRESS and gets 409. A key whose owner crashed is
 * reclaimed once its lock expires.
 */
@Service
public class IdempotencyService {

    private static final Duration LOCK_TTL = Duration.ofSeconds(30);
    private static final int MAX_KEY_LENGTH = 128;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public IdempotencyService(JdbcClient jdbc, TransactionTemplate tx, Clock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
    }

    public StoredResponse execute(String scope, String key, String requestHash, Supplier<StoredResponse> action) {
        if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("Idempotency-Key must be 1-" + MAX_KEY_LENGTH + " characters");
        }
        StoredResponse replay = tx.execute(status -> claim(scope, key, requestHash));
        if (replay != null) {
            return replay;
        }
        StoredResponse response;
        try {
            response = action.get();
        } catch (RuntimeException e) {
            // Nothing was promised to the client, so let it retry with the same key.
            jdbc.sql("DELETE FROM idempotency_keys WHERE scope = ? AND idempotency_key = ? AND status = 'IN_PROGRESS'")
                    .params(scope, key)
                    .update();
            throw e;
        }
        jdbc.sql("""
                        UPDATE idempotency_keys
                        SET status = 'COMPLETED', response_status = ?, response_body = ?
                        WHERE scope = ? AND idempotency_key = ?
                        """).params(response.status(), response.body(), scope, key).update();
        return response;
    }

    /** Returns a response to replay, or {@code null} if the caller now owns the key and must run the action. */
    private StoredResponse claim(String scope, String key, String requestHash) {
        var lockedUntil = Sql.ts(clock.instant().plus(LOCK_TTL));
        int inserted =
                jdbc.sql("""
                        INSERT INTO idempotency_keys (scope, idempotency_key, request_hash, status, locked_until)
                        VALUES (?, ?, ?, 'IN_PROGRESS', ?)
                        ON CONFLICT DO NOTHING
                        """).params(scope, key, requestHash, lockedUntil).update();
        if (inserted == 1) {
            return null;
        }
        var existing = jdbc.sql("""
                        SELECT request_hash, status, response_status, response_body, locked_until < ? AS expired
                        FROM idempotency_keys
                        WHERE scope = ? AND idempotency_key = ?
                        FOR UPDATE
                        """)
                .params(Sql.ts(clock.instant()), scope, key)
                .query((rs, n) -> new Existing(
                        rs.getString("request_hash"),
                        rs.getString("status"),
                        rs.getInt("response_status"),
                        rs.getString("response_body"),
                        rs.getBoolean("expired")))
                .single();
        if (!existing.requestHash().equals(requestHash)) {
            throw new BusinessRuleException("Idempotency-Key was already used with a different request body");
        }
        if (existing.status().equals("COMPLETED")) {
            return new StoredResponse(existing.responseStatus(), existing.responseBody(), true);
        }
        if (!existing.expired()) {
            throw new ConflictException("A request with this Idempotency-Key is still being processed");
        }
        jdbc.sql("UPDATE idempotency_keys SET locked_until = ? WHERE scope = ? AND idempotency_key = ?")
                .params(lockedUntil, scope, key)
                .update();
        return null;
    }

    private record Existing(
            String requestHash, String status, int responseStatus, String responseBody, boolean expired) {}
}
