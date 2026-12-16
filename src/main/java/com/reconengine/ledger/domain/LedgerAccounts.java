package com.reconengine.ledger.domain;

/** Chart of accounts. Codes match the rows seeded by the V1 migration. */
public final class LedgerAccounts {

    public static final String NODAL_BANK = "NODAL_BANK";
    public static final String SETTLEMENT_RECEIVABLE = "SETTLEMENT_RECEIVABLE";
    public static final String CUSTOMER_REFUND_PAYABLE = "CUSTOMER_REFUND_PAYABLE";
    public static final String SUSPENSE = "SUSPENSE";
    public static final String MDR_INCOME = "MDR_INCOME";
    public static final String GST_PAYABLE = "GST_PAYABLE";
    public static final String RECON_WRITE_OFF = "RECON_WRITE_OFF";

    private LedgerAccounts() {}

    public static String merchantPayable(String merchantId) {
        return "MERCHANT_PAYABLE:" + merchantId;
    }
}
