package com.reconengine.recon.domain;

import java.time.Instant;

/** One source's record of a transaction. Status is SUCCESS/FAILED/PENDING, SUCCESS/FAILED/DEEMED or CREDIT. */
public record Leg(
        long entryId, Source source, long amountPaise, String status, String rrn, String payerVpa, Instant txnAt) {

    public boolean isSuccess() {
        return status.equals("SUCCESS") || status.equals("DEEMED");
    }

    public boolean isFailed() {
        return status.equals("FAILED");
    }

    public boolean isPending() {
        return status.equals("PENDING");
    }
}
