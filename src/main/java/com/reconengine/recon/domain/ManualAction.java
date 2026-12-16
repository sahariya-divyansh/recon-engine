package com.reconengine.recon.domain;

import com.reconengine.recon.domain.MoneyMovement.FundsLocation;
import com.reconengine.shared.error.BusinessRuleException;

/** Resolutions a reviewer can propose. Each is only valid for breaks where it makes financial sense. */
public enum ManualAction {
    /** Return money held in suspense to the payer. */
    REFUND,
    /** Accept that an expected bank credit will never arrive. */
    WRITE_OFF,
    /** Close the break without moving money, e.g. after fixing a reference by hand. */
    ACCEPT_AS_IS;

    public void checkApplicableTo(Break brk) {
        switch (this) {
            case REFUND -> {
                if (brk.fundsLocation() != FundsLocation.SUSPENSE || brk.payerVpa() == null) {
                    throw new BusinessRuleException("REFUND needs funds held in suspense and a known payer");
                }
            }
            case WRITE_OFF -> {
                if (brk.type() != BreakType.MISSING_IN_BANK) {
                    throw new BusinessRuleException("WRITE_OFF applies only to MISSING_IN_BANK breaks");
                }
            }
            case ACCEPT_AS_IS -> {}
        }
    }
}
