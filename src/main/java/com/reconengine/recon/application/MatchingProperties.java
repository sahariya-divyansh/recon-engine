package com.reconengine.recon.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("recon.matching")
public record MatchingProperties(
        /* Days to wait for a late NPCI report or bank credit before calling it missing. */
        @DefaultValue("1") int settlementWindowDays,
        /* How far apart the bank and switch timestamps may be for a match without an RRN. */
        @DefaultValue("15m") Duration fuzzyTimeWindow,
        @DefaultValue("2000") int classifyBatchSize,
        /* A run also picks up payments from this many earlier days, so a skipped run loses nothing. */
        @DefaultValue("3") int internalLookbackDays) {}
