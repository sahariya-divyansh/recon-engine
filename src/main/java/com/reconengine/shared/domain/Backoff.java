package com.reconengine.shared.domain;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/** Exponential backoff with "full jitter", so retries from many workers do not arrive in synchronised waves. */
public record Backoff(Duration base, Duration max) {

    public Backoff {
        if (base.isNegative() || base.isZero() || max.compareTo(base) < 0) {
            throw new IllegalArgumentException("require 0 < base <= max");
        }
    }

    /** Upper bound of the delay before the given attempt (1-based), without jitter. */
    public Duration ceiling(int attempt) {
        int exponent = Math.min(Math.max(attempt - 1, 0), 30);
        long millis = base.toMillis() << exponent;
        return millis <= 0 || millis > max.toMillis() ? max : Duration.ofMillis(millis);
    }

    public Duration delayBefore(int attempt) {
        long ceiling = ceiling(attempt).toMillis();
        return Duration.ofMillis(ThreadLocalRandom.current().nextLong(ceiling / 2, ceiling + 1));
    }
}
