package com.reconengine.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reconengine.ledger.domain.JournalEntry;
import com.reconengine.ledger.domain.LedgerAccounts;
import com.reconengine.payment.domain.Merchant;
import com.reconengine.payment.domain.Payment;
import com.reconengine.payment.domain.PaymentAccounting;
import com.reconengine.payment.domain.PaymentStatus;
import com.reconengine.shared.domain.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JournalEntryTest {

    @Test
    void rejectsUnbalancedEntries() {
        assertThatThrownBy(() -> JournalEntry.builder("k", "d")
                        .debit(LedgerAccounts.NODAL_BANK, Money.ofPaise(100))
                        .credit(LedgerAccounts.SUSPENSE, Money.ofPaise(99))
                        .build())
                .hasMessageContaining("unbalanced");
    }

    @Test
    void skipsZeroLegsAndStillRequiresTwoLegs() {
        assertThatThrownBy(() -> JournalEntry.builder("k", "d")
                        .debit(LedgerAccounts.NODAL_BANK, Money.ZERO)
                        .credit(LedgerAccounts.SUSPENSE, Money.ZERO)
                        .build())
                .hasMessageContaining("at least two postings");
    }

    @Test
    void successfulPaymentSplitsGrossIntoMerchantFeeAndTax() {
        Merchant merchant = new Merchant("M1", "Shop", "shop@upi", 150);
        Payment payment = new Payment(
                UUID.randomUUID(),
                "M1",
                "O1",
                "a@ok",
                Money.ofPaise(10_000),
                PaymentStatus.SUCCESS,
                "412345678901",
                null,
                LocalDate.now(),
                0,
                Instant.now(),
                Instant.now());

        JournalEntry entry = PaymentAccounting.success(payment, merchant);

        assertThat(entry.postings())
                .extracting(p -> p.accountCode() + "=" + p.amountPaise())
                .containsExactlyInAnyOrder(
                        "SETTLEMENT_RECEIVABLE=10000",
                        "MERCHANT_PAYABLE:M1=-9823",
                        "MDR_INCOME=-150",
                        "GST_PAYABLE=-27");
    }
}
