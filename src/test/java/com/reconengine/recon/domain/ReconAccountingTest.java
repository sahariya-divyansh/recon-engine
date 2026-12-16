package com.reconengine.recon.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.reconengine.ledger.domain.JournalEntry;
import org.junit.jupiter.api.Test;

class ReconAccountingTest {

    @Test
    void booksOnlyTheDifferenceWhenALateCreditReopensAGroup() {
        MoneyMovement alreadyBooked = MoneyMovement.settle(500);
        MoneyMovement nowExpected = new MoneyMovement(500, 500, 0);

        JournalEntry entry =
                ReconAccounting.bankCredits(7, nowExpected, alreadyBooked).orElseThrow();

        assertThat(entry.postings())
                .extracting(p -> p.accountCode() + "=" + p.amountPaise())
                .containsExactlyInAnyOrder("NODAL_BANK=500", "CUSTOMER_REFUND_PAYABLE=-500");
    }

    @Test
    void nothingToBookWhenNothingChanged() {
        assertThat(ReconAccounting.bankCredits(7, MoneyMovement.settle(500), MoneyMovement.settle(500)))
                .isEmpty();
    }
}
