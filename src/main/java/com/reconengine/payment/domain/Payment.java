package com.reconengine.payment.domain;

import com.reconengine.shared.domain.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record Payment(
        UUID id,
        String merchantId,
        String merchantOrderId,
        String payerVpa,
        Money amount,
        PaymentStatus status,
        String rrn,
        String failureReason,
        LocalDate businessDate,
        int statusCheckAttempts,
        Instant createdAt,
        Instant updatedAt) {}
