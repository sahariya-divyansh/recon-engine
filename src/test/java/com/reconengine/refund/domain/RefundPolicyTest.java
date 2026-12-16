package com.reconengine.refund.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.reconengine.shared.domain.Backoff;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RefundPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private final RefundPolicy policy = new RefundPolicy(3, new Backoff(Duration.ofSeconds(1), Duration.ofMinutes(1)));

    @Test
    void executedIsTerminal() {
        var decision = policy.decide(new BankResult.Executed("B1"), 1, NOW);
        assertThat(decision.status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(decision.bankRefundId()).isEqualTo("B1");
    }

    @Test
    void timeoutNeverLeadsToABlindRetry() {
        var decision = policy.decide(new BankResult.Unknown("timeout"), 1, NOW);
        assertThat(decision.status()).isEqualTo(RefundStatus.OUTCOME_UNKNOWN);
        assertThat(decision.status().requiresStatusCheck()).isTrue();
        assertThat(decision.nextAttemptAt()).isAfter(NOW);
    }

    @Test
    void definitiveRejectionIsRetriedUntilAttemptsRunOut() {
        assertThat(policy.decide(new BankResult.Rejected("busy", true), 1, NOW).status())
                .isEqualTo(RefundStatus.RETRY_SCHEDULED);
        assertThat(policy.decide(new BankResult.Rejected("busy", true), 3, NOW).status())
                .isEqualTo(RefundStatus.DEAD);
    }

    @Test
    void nonRetryableRejectionGoesStraightToAHuman() {
        assertThat(policy.decide(new BankResult.Rejected("account closed", false), 1, NOW)
                        .status())
                .isEqualTo(RefundStatus.DEAD);
    }
}
