package com.reconengine.recon.application;

import java.time.Instant;

/** A normalised line from an NPCI report or a bank statement, ready to be matched. */
public record ExternalEntry(
        int lineNo,
        String txnRef,
        String rrn,
        long amountPaise,
        String payerVpa,
        String status,
        Instant txnAt,
        String raw) {}
