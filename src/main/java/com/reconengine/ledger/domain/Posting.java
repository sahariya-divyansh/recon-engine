package com.reconengine.ledger.domain;

import java.util.Objects;

/** One leg of a journal entry. Debits are positive, credits negative. */
public record Posting(String accountCode, long amountPaise) {

    public Posting {
        Objects.requireNonNull(accountCode, "accountCode");
        if (amountPaise == 0) {
            throw new IllegalArgumentException("a posting must move money");
        }
    }
}
