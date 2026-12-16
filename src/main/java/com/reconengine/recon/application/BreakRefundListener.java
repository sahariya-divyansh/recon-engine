package com.reconengine.recon.application;

import com.reconengine.recon.application.port.BreakStore;
import com.reconengine.recon.domain.BreakStatus;
import com.reconengine.refund.application.port.RefundOutcomeListener;
import com.reconengine.refund.domain.Refund;
import java.time.Clock;
import org.springframework.stereotype.Component;

/** Closes the loop from the refund pipeline back to the break that requested the refund. */
@Component
class BreakRefundListener implements RefundOutcomeListener {

    private final BreakStore breaks;
    private final Clock clock;

    BreakRefundListener(BreakStore breaks, Clock clock) {
        this.breaks = breaks;
        this.clock = clock;
    }

    @Override
    public void onRefundExecuted(Refund refund) {
        breaks.updateStatus(
                refund.breakId(),
                BreakStatus.RESOLVED,
                clock.instant(),
                "Refund " + refund.refundRef() + " executed by the bank (" + refund.bankRefundId() + ")");
    }

    @Override
    public void onRefundDead(Refund refund) {
        breaks.updateStatus(
                refund.breakId(),
                BreakStatus.AWAITING_REVIEW,
                null,
                "Refund " + refund.refundRef() + " failed permanently: " + refund.lastError());
    }
}
