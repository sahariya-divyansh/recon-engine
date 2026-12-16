-- Double-entry ledger.
--
-- Sign convention: debits are positive, credits are negative, amounts in paise (BIGINT).
-- Invariants enforced by the database itself, not only by application code:
--   1. every journal entry balances to zero, has at least two legs, and is written whole in one statement,
--   2. journal entries and postings are append-only (corrections are new reversing entries),
--   3. account_balances is maintained by a statement-level trigger, so it can never drift from postings.

CREATE TABLE ledger_accounts (
    code        text PRIMARY KEY,
    type        text        NOT NULL CHECK (type IN ('ASSET', 'LIABILITY', 'INCOME', 'EXPENSE')),
    description text        NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE journal_entries (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- One business event produces exactly one journal entry, e.g. 'payment-success:<payment id>'.
    idempotency_key text        NOT NULL UNIQUE,
    description     text        NOT NULL,
    reference_type  text        NOT NULL,
    reference_id    text        NOT NULL,
    posted_at       timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX journal_entries_reference_idx ON journal_entries (reference_type, reference_id);

CREATE TABLE postings (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    journal_entry_id bigint NOT NULL REFERENCES journal_entries (id),
    -- No foreign key here on purpose: every posting flows through ledger_apply_postings into
    -- account_balances, whose foreign key rejects an unknown account once per account per batch instead
    -- of once per posting row (a million lookups for a 200k-payment day).
    account_code     text   NOT NULL,
    amount_paise     bigint NOT NULL CHECK (amount_paise <> 0)
);

CREATE INDEX postings_journal_entry_idx ON postings (journal_entry_id);
CREATE INDEX postings_account_idx ON postings (account_code);

CREATE TABLE account_balances (
    account_code  text PRIMARY KEY REFERENCES ledger_accounts (code),
    balance_paise bigint      NOT NULL DEFAULT 0,
    updated_at    timestamptz NOT NULL DEFAULT now()
);

-- (1) Balanced entries, checked once per statement rather than once per row.
-- A journal entry and all of its legs must be written by a single statement (a data-modifying CTE), so
-- both checks below see the complete entry. Row-level deferred constraint triggers would also work, but
-- they run one sub-query per posting at COMMIT: profiling showed over a million of them for a 200k-payment
-- day. Statement-level triggers with transition tables do the same validation as two set-based queries
-- per batch.

-- Every new entry has legs (rejects an entry inserted on its own).
CREATE FUNCTION ledger_assert_entries_have_postings() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    bad bigint;
BEGIN
    -- A scalar sub-query is always one index probe per entry. NOT EXISTS would be planned as an anti-join,
    -- and with no statistics on the transition table the planner can choose to hash all of postings.
    SELECT ne.id INTO bad
    FROM new_entries ne
    WHERE (SELECT count(*) FROM postings p WHERE p.journal_entry_id = ne.id) < 2
    LIMIT 1;
    IF FOUND THEN
        RAISE EXCEPTION 'journal entry % is unbalanced (fewer than two postings written with it)', bad
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END
$$;

CREATE TRIGGER journal_entries_have_postings
    AFTER INSERT ON journal_entries
    REFERENCING NEW TABLE AS new_entries
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_assert_entries_have_postings();

-- The legs written for each entry sum to zero, number at least two, and are all of its legs: no entry
-- can gain postings after it was first written.
CREATE FUNCTION ledger_assert_postings_balanced() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    bad record;
BEGIN
    SELECT t.journal_entry_id, t.total, t.legs,
           (SELECT count(*) FROM postings p WHERE p.journal_entry_id = t.journal_entry_id) AS all_legs
    INTO bad
    FROM (SELECT journal_entry_id, sum(amount_paise) AS total, count(*) AS legs
          FROM new_postings
          GROUP BY journal_entry_id) t
    WHERE t.total <> 0
       OR t.legs < 2
       OR (SELECT count(*) FROM postings p WHERE p.journal_entry_id = t.journal_entry_id) <> t.legs
    LIMIT 1;
    IF FOUND THEN
        IF bad.all_legs <> bad.legs THEN
            RAISE EXCEPTION 'journal entry % already has postings; post a new entry instead', bad.journal_entry_id
                USING ERRCODE = 'check_violation';
        END IF;
        RAISE EXCEPTION 'journal entry % is unbalanced (sum=%, legs=%)', bad.journal_entry_id, bad.total, bad.legs
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END
$$;

CREATE TRIGGER postings_balanced
    AFTER INSERT ON postings
    REFERENCING NEW TABLE AS new_postings
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_assert_postings_balanced();

-- (2) Append-only.
CREATE FUNCTION ledger_reject_mutation() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'ledger is append-only: % on % is not allowed; post a reversing entry instead', TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'restrict_violation';
END
$$;

CREATE TRIGGER journal_entries_append_only
    BEFORE UPDATE OR DELETE ON journal_entries
    FOR EACH ROW EXECUTE FUNCTION ledger_reject_mutation();

CREATE TRIGGER postings_append_only
    BEFORE UPDATE OR DELETE ON postings
    FOR EACH ROW EXECUTE FUNCTION ledger_reject_mutation();

-- (3) Balances. A statement-level trigger with a transition table aggregates a whole batch of postings
-- into one UPDATE per account, instead of one UPDATE per posting row on hot accounts like NODAL_BANK.
CREATE FUNCTION ledger_apply_postings() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    INSERT INTO account_balances (account_code, balance_paise, updated_at)
    SELECT account_code, sum(amount_paise), now()
    FROM new_postings
    GROUP BY account_code
    ORDER BY account_code -- consistent lock order across concurrent transactions avoids deadlocks
    ON CONFLICT (account_code) DO UPDATE
        SET balance_paise = account_balances.balance_paise + excluded.balance_paise,
            updated_at    = excluded.updated_at;
    RETURN NULL;
END
$$;

CREATE TRIGGER postings_maintain_balances
    AFTER INSERT ON postings
    REFERENCING NEW TABLE AS new_postings
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_apply_postings();

INSERT INTO ledger_accounts (code, type, description)
VALUES ('NODAL_BANK', 'ASSET', 'Funds held in the nodal (escrow) bank account'),
       ('SETTLEMENT_RECEIVABLE', 'ASSET', 'Successful payments not yet credited by the bank'),
       ('CUSTOMER_REFUND_PAYABLE', 'LIABILITY', 'Money received that must be returned to payers'),
       ('SUSPENSE', 'LIABILITY', 'Bank credits that could not be attributed to any payment'),
       ('MDR_INCOME', 'INCOME', 'Merchant discount rate earned'),
       ('GST_PAYABLE', 'LIABILITY', 'GST collected on MDR, owed to the government'),
       ('RECON_WRITE_OFF', 'EXPENSE', 'Amounts written off after manual review');
