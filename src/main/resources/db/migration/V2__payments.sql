CREATE TABLE merchants (
    id         text PRIMARY KEY CHECK (id ~ '^[A-Z0-9_]{3,32}$'),
    name       text        NOT NULL,
    vpa        text        NOT NULL UNIQUE,
    -- Merchant discount rate in basis points (1 bps = 0.01%).
    mdr_bps    int         NOT NULL DEFAULT 0 CHECK (mdr_bps BETWEEN 0 AND 1000),
    created_at timestamptz NOT NULL DEFAULT now()
);

-- Every merchant gets its own payable account, created in the same transaction as the merchant.
CREATE FUNCTION merchants_open_payable_account() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    INSERT INTO ledger_accounts (code, type, description)
    VALUES ('MERCHANT_PAYABLE:' || NEW.id, 'LIABILITY', 'Amount owed to merchant ' || NEW.id)
    ON CONFLICT (code) DO NOTHING;
    RETURN NEW;
END
$$;

CREATE TRIGGER merchants_open_payable_account
    AFTER INSERT ON merchants
    FOR EACH ROW EXECUTE FUNCTION merchants_open_payable_account();

CREATE TABLE payments (
    -- UUIDv7: time-ordered, so inserts append to the right edge of the B-tree instead of splitting random pages.
    id                    uuid PRIMARY KEY,
    merchant_id           text        NOT NULL REFERENCES merchants (id),
    merchant_order_id     text        NOT NULL,
    payer_vpa             text        NOT NULL,
    amount_paise          bigint      NOT NULL CHECK (amount_paise > 0),
    status                text        NOT NULL CHECK (status IN ('INITIATED', 'PENDING', 'SUCCESS', 'FAILED')),
    -- Retrieval reference number assigned by the UPI switch; unknown until the switch answers.
    -- text + CHECK rather than char(12): char pads with blanks and compares as bpchar, so a text
    -- parameter silently forces a cast that disables the index.
    rrn                   text CHECK (rrn ~ '^[0-9]{12}$'),
    failure_reason        text,
    -- Business day in IST; reconciliation is done per business day.
    business_date         date        NOT NULL,
    status_check_attempts int         NOT NULL DEFAULT 0,
    next_status_check_at  timestamptz,
    version               int         NOT NULL DEFAULT 0,
    created_at            timestamptz NOT NULL,
    updated_at            timestamptz NOT NULL,
    CONSTRAINT payments_merchant_order_uq UNIQUE (merchant_id, merchant_order_id),
    CONSTRAINT payments_terminal_has_no_check CHECK (status IN ('INITIATED', 'PENDING') OR next_status_check_at IS NULL)
);

CREATE UNIQUE INDEX payments_rrn_uq ON payments (rrn) WHERE rrn IS NOT NULL;
CREATE INDEX payments_business_date_idx ON payments (business_date);
-- Partial index: only non-terminal payments are ever polled, so the index stays tiny.
CREATE INDEX payments_status_check_due_idx ON payments (next_status_check_at) WHERE status IN ('INITIATED', 'PENDING');

CREATE TABLE idempotency_keys (
    scope           text        NOT NULL,
    idempotency_key text        NOT NULL,
    request_hash    text        NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    status          text        NOT NULL CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    response_status int,
    response_body   text,
    -- An IN_PROGRESS key whose owner crashed becomes reclaimable after this instant.
    locked_until    timestamptz NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (scope, idempotency_key)
);

CREATE INDEX idempotency_keys_created_idx ON idempotency_keys (created_at);
