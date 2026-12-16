package com.reconengine.refund.domain;

import com.reconengine.ledger.domain.JournalEntry;
import com.reconengine.ledger.domain.LedgerAccounts;

public final class RefundAccounting {

    private RefundAccounting() {}

    /** Money leaves the nodal account and the obligation to the payer is settled. */
    public static JournalEntry executed(Refund refund) {
        return JournalEntry.builder("refund-executed:" + refund.id(), "Refund executed to payer")
                .reference("REFUND", refund.id())
                .debit(LedgerAccounts.CUSTOMER_REFUND_PAYABLE, refund.amount())
                .credit(LedgerAccounts.NODAL_BANK, refund.amount())
                .build();
    }
}
