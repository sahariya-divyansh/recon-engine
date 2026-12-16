package com.reconengine.recon.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** Everything known about one transaction at classification time. */
public record GroupSnapshot(
        long groupId,
        String txnRef,
        LocalDate businessDate,
        Optional<Leg> internal,
        Optional<Leg> npci,
        List<Leg> bankCredits,
        MoneyMovement alreadyBooked) {

    public GroupSnapshot {
        bankCredits = List.copyOf(bankCredits);
    }

    public long bankTotalPaise() {
        return bankCredits.stream().mapToLong(Leg::amountPaise).sum();
    }

    /** The best-known RRN: the switch's, then ours, then the bank's. */
    public String rrn() {
        return npci.map(Leg::rrn)
                .or(() -> internal.map(Leg::rrn))
                .or(() -> bankCredits.stream()
                        .map(Leg::rrn)
                        .filter(r -> r != null)
                        .findFirst())
                .orElse(null);
    }

    public String payerVpa() {
        return npci.map(Leg::payerVpa)
                .or(() -> internal.map(Leg::payerVpa))
                .or(() -> bankCredits.stream()
                        .map(Leg::payerVpa)
                        .filter(v -> v != null)
                        .findFirst())
                .orElse(null);
    }
}
