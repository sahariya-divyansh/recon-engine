package com.reconengine.recon.domain;

public enum ResolutionAction {
    /** Return the payer's money through the refund pipeline. */
    AUTO_REFUND,
    /** Evidence shows the payment succeeded: mark it SUCCESS. */
    AUTO_CONFIRM_PAYMENT,
    /** Evidence shows no money moved: mark it FAILED. */
    AUTO_FAIL_PAYMENT,
    /** A human must decide (maker-checker). */
    MANUAL_REVIEW;

    public boolean isAutomatic() {
        return this != MANUAL_REVIEW;
    }
}
