package com.reconengine.ingestion.domain;

import java.time.Instant;

/** The result of parsing one line of a statement file. */
public sealed interface ParsedLine {

    record Accepted(String txnRef, String rrn, long amountPaise, String payerVpa, String status, Instant txnAt)
            implements ParsedLine {}

    /** Malformed: kept in quarantine with the reason, for an operator to inspect. */
    record Rejected(String reason) implements ParsedLine {}

    /** Well-formed but out of scope (e.g. a debit line on a collections statement). */
    record Skipped(String reason) implements ParsedLine {}
}
