package com.reconengine.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class BackoffTest {

    private final Backoff backoff = new Backoff(Duration.ofSeconds(1), Duration.ofSeconds(30));

    @Test
    void ceilingDoublesUntilTheCap() {
        assertThat(backoff.ceiling(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(backoff.ceiling(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(backoff.ceiling(5)).isEqualTo(Duration.ofSeconds(16));
        assertThat(backoff.ceiling(6)).isEqualTo(Duration.ofSeconds(30));
        assertThat(backoff.ceiling(500)).isEqualTo(Duration.ofSeconds(30));
    }

    @RepeatedTest(50)
    void jitteredDelayStaysWithinHalfToFullCeiling() {
        Duration delay = backoff.delayBefore(4);
        assertThat(delay).isBetween(Duration.ofSeconds(4), Duration.ofSeconds(8));
    }
}
