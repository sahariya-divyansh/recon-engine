package com.reconengine.payment.domain;

import com.reconengine.ledger.domain.JournalEntry;
import com.reconengine.ledger.domain.LedgerAccounts;

/**
 * Ledger impact of a successful payment: the switch owes us the gross amount until the bank credits it;
 * the merchant is owed the gross minus MDR and GST.
 */
public final class PaymentAccounting {

    private PaymentAccounting() {}

    public static JournalEntry success(Payment payment, Merchant merchant) {
        Merchant.Fees fees = merchant.feesOn(payment.amount());
        return JournalEntry.builder("payment-success:" + payment.id(), "UPI payment succeeded")
                .reference("PAYMENT", payment.id())
                .debit(LedgerAccounts.SETTLEMENT_RECEIVABLE, payment.amount())
                .credit(LedgerAccounts.merchantPayable(merchant.id()), fees.netToMerchant())
                .credit(LedgerAccounts.MDR_INCOME, fees.mdr())
                .credit(LedgerAccounts.GST_PAYABLE, fees.gst())
                .build();
    }
}
