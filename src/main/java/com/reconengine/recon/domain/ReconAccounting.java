package com.reconengine.recon.domain;

import com.reconengine.ledger.domain.JournalEntry;
import com.reconengine.ledger.domain.LedgerAccounts;
import com.reconengine.shared.domain.Money;
import java.util.Optional;

public final class ReconAccounting {

    private ReconAccounting() {}

    /**
     * Books a group's bank credits: debit the nodal account, credit wherever the money belongs. Only the
     * difference from what is already booked is posted, so a group re-opened by a late credit never books
     * the same rupee twice. The key encodes the target totals, which makes the posting idempotent.
     */
    public static Optional<JournalEntry> bankCredits(long groupId, MoneyMovement target, MoneyMovement booked) {
        long settle = target.settlePaise() - booked.settlePaise();
        long refund = target.refundPayablePaise() - booked.refundPayablePaise();
        long suspense = target.suspensePaise() - booked.suspensePaise();
        if (settle == 0 && refund == 0 && suspense == 0) {
            return Optional.empty();
        }
        String key = "recon-bank-credit:%d:%d:%d:%d"
                .formatted(groupId, target.settlePaise(), target.refundPayablePaise(), target.suspensePaise());
        return Optional.of(JournalEntry.builder(key, "Bank credit reconciled")
                .reference("RECON_GROUP", groupId)
                .debit(LedgerAccounts.NODAL_BANK, Money.ofPaise(settle + refund + suspense))
                .credit(LedgerAccounts.SETTLEMENT_RECEIVABLE, Money.ofPaise(settle))
                .credit(LedgerAccounts.CUSTOMER_REFUND_PAYABLE, Money.ofPaise(refund))
                .credit(LedgerAccounts.SUSPENSE, Money.ofPaise(suspense))
                .build());
    }

    /** A reviewer decided money held in suspense belongs to the payer. */
    public static JournalEntry suspenseToRefund(long breakId, Money amount) {
        return JournalEntry.builder("break-refund-approved:" + breakId, "Suspense released for refund")
                .reference("BREAK", breakId)
                .debit(LedgerAccounts.SUSPENSE, amount)
                .credit(LedgerAccounts.CUSTOMER_REFUND_PAYABLE, amount)
                .build();
    }

    /** A reviewer decided an expected bank credit will never arrive. */
    public static JournalEntry writeOffReceivable(long breakId, Money amount) {
        return JournalEntry.builder("break-write-off:" + breakId, "Receivable written off")
                .reference("BREAK", breakId)
                .debit(LedgerAccounts.RECON_WRITE_OFF, amount)
                .credit(LedgerAccounts.SETTLEMENT_RECEIVABLE, amount)
                .build();
    }
}
