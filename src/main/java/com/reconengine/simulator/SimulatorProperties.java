package com.reconengine.simulator;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Behaviour of the sandbox UPI switch and bank. There are no real NPCI or bank integrations in this
 * repository; these adapters implement the same ports and fail in the ways the real systems do.
 */
@ConfigurationProperties("recon.simulator")
public record SimulatorProperties(
        @DefaultValue("0.90") double switchSuccessRate,
        @DefaultValue("0.05") double switchFailureRate,
        @DefaultValue("0.03") double refundRejectRate,
        @DefaultValue("0.03") double refundTimeoutBeforeExecutionRate,
        @DefaultValue("0.03") double refundTimeoutAfterExecutionRate,
        @DefaultValue("true") boolean bankDeduplicatesRefunds,
        @DefaultValue("./data/generated") String outputDir) {}
