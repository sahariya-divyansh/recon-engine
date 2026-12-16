package com.reconengine.refund.domain;

/** What the bank told us when we submitted a refund or asked for its status. */
public sealed interface BankResult {

    /** The refund has been executed. */
    record Executed(String bankRefundId) implements BankResult {}

    /** The bank definitively did not execute it. */
    record Rejected(String reason, boolean retryable) implements BankResult {}

    /** Status lookup: the bank has no refund with this reference. */
    record NotFound() implements BankResult {}

    /** Timeout or ambiguous answer: it may or may not have been executed. */
    record Unknown(String reason) implements BankResult {}
}
