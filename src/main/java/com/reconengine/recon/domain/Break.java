package com.reconengine.recon.domain;

import com.reconengine.recon.domain.MoneyMovement.FundsLocation;
import java.time.Instant;
import java.time.LocalDate;

public record Break(
        long id,
        long groupId,
        BreakType type,
        Severity severity,
        BreakStatus status,
        ResolutionAction resolutionAction,
        long amountPaise,
        FundsLocation fundsLocation,
        String txnRef,
        String rrn,
        String payerVpa,
        LocalDate businessDate,
        Instant detectedAt,
        LocalDate tatDeadline,
        Instant resolvedAt,
        String resolutionNote) {}
