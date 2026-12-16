package com.reconengine.payment.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("recon.payments")
public record PaymentProperties(
        /* Safety net: a payment stuck in INITIATED (crash between insert and switch call) is checked after this. */
        @DefaultValue("2m") Duration initiatedCheckDelay,
        @DefaultValue("30s") Duration statusCheckBase,
        @DefaultValue("10m") Duration statusCheckMax,
        @DefaultValue("8") int statusCheckMaxAttempts,
        @DefaultValue("100") int statusCheckBatchSize,
        @DefaultValue("1m") Duration statusCheckLease) {}
