package com.reconengine.recon.domain;

/** The three independent views of a UPI transaction that reconciliation compares. */
public enum Source {
    /** Our own payment records. */
    INTERNAL,
    /** The UPI switch's settlement report. */
    NPCI,
    /** Credits on the nodal bank account statement. */
    BANK
}
