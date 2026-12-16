package com.reconengine.refund.application;

import com.reconengine.shared.domain.Money;
import java.time.LocalDate;

public record RefundRequest(
        long breakId, String txnRef, String originalRrn, String payerVpa, Money amount, LocalDate tatDeadline) {}
