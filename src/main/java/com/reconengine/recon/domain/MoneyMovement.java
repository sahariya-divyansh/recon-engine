package com.reconengine.recon.domain;

/**
 * Where the money that reached the nodal account goes in the ledger: settles a receivable, becomes owed to
 * the payer, or waits in suspense for a human. Every rupee credited by the bank lands in exactly one place.
 */
public record MoneyMovement(long settlePaise, long refundPayablePaise, long suspensePaise) {

    public static final MoneyMovement NONE = new MoneyMovement(0, 0, 0);

    public MoneyMovement {
        if (settlePaise < 0 || refundPayablePaise < 0 || suspensePaise < 0) {
            throw new IllegalArgumentException("money movements must not be negative");
        }
    }

    public static MoneyMovement settle(long paise) {
        return new MoneyMovement(paise, 0, 0);
    }

    public static MoneyMovement refund(long paise) {
        return new MoneyMovement(0, paise, 0);
    }

    public static MoneyMovement suspense(long paise) {
        return new MoneyMovement(0, 0, paise);
    }

    public long totalPaise() {
        return settlePaise + refundPayablePaise + suspensePaise;
    }

    public FundsLocation fundsLocation() {
        if (refundPayablePaise > 0) {
            return FundsLocation.REFUND_PAYABLE;
        }
        return suspensePaise > 0 ? FundsLocation.SUSPENSE : FundsLocation.NONE;
    }

    public enum FundsLocation {
        NONE,
        SUSPENSE,
        REFUND_PAYABLE
    }
}
