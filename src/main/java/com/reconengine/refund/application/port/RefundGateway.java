package com.reconengine.refund.application.port;

import com.reconengine.refund.domain.BankResult;
import com.reconengine.refund.domain.Refund;

/**
 * The bank's refund API. {@link #submit} must return {@link BankResult.Unknown} on timeout rather than
 * throw, and must give up before the worker's lease expires.
 */
public interface RefundGateway {

    BankResult submit(Refund refund);

    BankResult status(String refundRef);
}
