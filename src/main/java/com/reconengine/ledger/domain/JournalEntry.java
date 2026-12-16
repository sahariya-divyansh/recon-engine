package com.reconengine.ledger.domain;

import com.reconengine.shared.domain.Money;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A balanced set of postings recording one business event. The idempotency key identifies the event, so
 * recording it twice (a retried job, a duplicate callback) has no effect. The database enforces the same
 * balance rule at commit; checking here as well fails fast with a clear message.
 */
public record JournalEntry(
        String idempotencyKey, String description, String referenceType, String referenceId, List<Posting> postings) {

    public JournalEntry {
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(description, "description");
        postings = List.copyOf(postings);
        if (postings.size() < 2) {
            throw new IllegalArgumentException("a journal entry needs at least two postings");
        }
        long sum = postings.stream().mapToLong(Posting::amountPaise).reduce(0, Math::addExact);
        if (sum != 0) {
            throw new IllegalArgumentException("journal entry " + idempotencyKey + " is unbalanced by " + sum);
        }
    }

    public static Builder builder(String idempotencyKey, String description) {
        return new Builder(idempotencyKey, description);
    }

    public static final class Builder {

        private final String idempotencyKey;
        private final String description;
        private final List<Posting> postings = new ArrayList<>();
        private String referenceType = "NONE";
        private String referenceId = "-";

        private Builder(String idempotencyKey, String description) {
            this.idempotencyKey = idempotencyKey;
            this.description = description;
        }

        public Builder reference(String type, Object id) {
            this.referenceType = type;
            this.referenceId = String.valueOf(id);
            return this;
        }

        /** Zero amounts are skipped, so optional legs such as a 0% MDR need no special casing. */
        public Builder debit(String account, Money amount) {
            if (!amount.isZero()) {
                postings.add(new Posting(account, amount.paise()));
            }
            return this;
        }

        public Builder credit(String account, Money amount) {
            if (!amount.isZero()) {
                postings.add(new Posting(account, -amount.paise()));
            }
            return this;
        }

        public JournalEntry build() {
            return new JournalEntry(idempotencyKey, description, referenceType, referenceId, postings);
        }
    }
}
