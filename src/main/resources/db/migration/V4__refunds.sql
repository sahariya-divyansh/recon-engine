CREATE TABLE refunds (
    id              uuid PRIMARY KEY,
    -- Sent to the bank on every attempt, so a retried request is recognised as the same refund.
    refund_ref      text        NOT NULL UNIQUE,
    -- One refund per break: a second refund for the same problem is impossible at the database level.
    break_id        bigint      NOT NULL UNIQUE REFERENCES breaks (id),
    txn_ref         text,
    original_rrn    text,
    payer_vpa       text        NOT NULL,
    amount_paise    bigint      NOT NULL CHECK (amount_paise > 0),
    status          text        NOT NULL CHECK (status IN ('PENDING', 'IN_FLIGHT', 'RETRY_SCHEDULED', 'OUTCOME_UNKNOWN', 'SUCCEEDED', 'DEAD')),
    attempts        int         NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL,
    -- Lease + fencing token for the worker that currently owns the refund.
    lease_until     timestamptz,
    lease_token     uuid,
    bank_refund_id  text,
    last_error      text,
    tat_deadline    date        NOT NULL,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    completed_at    timestamptz,
    CONSTRAINT refunds_in_flight_has_lease CHECK ((status = 'IN_FLIGHT') = (lease_token IS NOT NULL))
);

CREATE INDEX refunds_due_idx ON refunds (next_attempt_at) WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'OUTCOME_UNKNOWN');
CREATE INDEX refunds_lease_idx ON refunds (lease_until) WHERE status = 'IN_FLIGHT';
CREATE INDEX refunds_status_idx ON refunds (status);
