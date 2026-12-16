package com.reconengine.payment.domain;

import com.reconengine.shared.domain.Money;

public record Merchant(String id, String name, String vpa, int mdrBps) {

    /** GST rate applied to the MDR (18% in India). */
    public static final int GST_ON_MDR_PERCENT = 18;

    public Fees feesOn(Money gross) {
        Money mdr = gross.basisPoints(mdrBps);
        Money gst = mdr.percent(GST_ON_MDR_PERCENT);
        return new Fees(mdr, gst, gross.minus(mdr).minus(gst));
    }

    public record Fees(Money mdr, Money gst, Money netToMerchant) {}
}
