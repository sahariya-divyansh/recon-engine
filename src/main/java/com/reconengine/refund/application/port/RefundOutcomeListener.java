package com.reconengine.refund.application.port;

import com.reconengine.refund.domain.Refund;

/**
 * Callback for whoever requested a refund, invoked inside the transaction that records the outcome. Lets
 * the refund module report back without depending on its callers.
 */
public interface RefundOutcomeListener {

    void onRefundExecuted(Refund refund);

    void onRefundDead(Refund refund);
}
