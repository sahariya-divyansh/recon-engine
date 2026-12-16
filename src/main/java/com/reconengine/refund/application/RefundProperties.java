package com.reconengine.refund.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("recon.refunds")
public record RefundProperties(
        @DefaultValue("50") int batchSize,
        @DefaultValue("8") int maxAttempts,
        @DefaultValue("5s") Duration backoffBase,
        @DefaultValue("30m") Duration backoffMax,
        /* Must comfortably exceed the bank call timeout, or two workers could own one refund. */
        @DefaultValue("60s") Duration lease,
        @DefaultValue("10s") Duration bankTimeout) {

    public RefundProperties {
        if (lease.compareTo(bankTimeout.multipliedBy(2)) < 0) {
            throw new IllegalArgumentException("recon.refunds.lease must be at least twice recon.refunds.bank-timeout");
        }
    }
}
