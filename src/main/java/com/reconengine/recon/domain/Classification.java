package com.reconengine.recon.domain;

/** The result of comparing the sources of one transaction. */
public sealed interface Classification {

    /** All sources agree. {@code outcome} is MATCHED (money moved) or MATCHED_FAILED (nothing moved). */
    record Matched(String outcome, MoneyMovement movement) implements Classification {}

    /** Not decidable yet: a source is expected later (files arrive on T+1). Re-evaluated on the next run. */
    record Waiting(String reason) implements Classification {}

    /** The sources disagree. {@code amountAtStakePaise} is what a resolution would move. */
    record Broken(BreakType type, long amountAtStakePaise, MoneyMovement movement) implements Classification {}
}
