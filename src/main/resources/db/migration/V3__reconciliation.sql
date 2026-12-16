CREATE TABLE statement_files (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source         text        NOT NULL CHECK (source IN ('NPCI', 'BANK')),
    file_name      text        NOT NULL,
    -- The same file delivered twice (SFTP retry, operator re-upload) is rejected by content hash.
    sha256         text        NOT NULL UNIQUE CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    business_date  date        NOT NULL,
    total_lines    int         NOT NULL DEFAULT 0,
    accepted_lines int         NOT NULL DEFAULT 0,
    rejected_lines int         NOT NULL DEFAULT 0,
    skipped_lines  int         NOT NULL DEFAULT 0,
    received_at    timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE quarantined_lines (
    id      bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    file_id bigint NOT NULL REFERENCES statement_files (id),
    line_no int    NOT NULL,
    raw     text   NOT NULL,
    reason  text   NOT NULL,
    UNIQUE (file_id, line_no)
);

-- A group is one real-world transaction as seen by up to three sources.
CREATE TABLE recon_groups (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- Our payment id, or 'BANK-LINE:<entry id>' for a bank credit that matched no payment.
    txn_ref       text        NOT NULL UNIQUE,
    rrn           text CHECK (rrn ~ '^[0-9]{12}$'),
    business_date date        NOT NULL,
    status        text        NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'MATCHED', 'BREAK')),
    outcome       text,
    -- What has already been booked to the ledger for this group's bank credits. A group re-opened by a
    -- late credit books only the difference, so no rupee is ever booked twice.
    booked_settle_paise   bigint NOT NULL DEFAULT 0,
    booked_refund_paise   bigint NOT NULL DEFAULT 0,
    booked_suspense_paise bigint NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL DEFAULT now(),
    evaluated_at  timestamptz
);

CREATE INDEX recon_groups_rrn_idx ON recon_groups (rrn) WHERE rrn IS NOT NULL;
CREATE INDEX recon_groups_open_idx ON recon_groups (id) WHERE status = 'OPEN';
CREATE INDEX recon_groups_date_status_idx ON recon_groups (business_date, status);

-- One row per record from any source. The largest table in the system, so it is range-partitioned by
-- business date: old months can be detached and archived without a single DELETE.
CREATE TABLE recon_entries (
    id            bigint GENERATED ALWAYS AS IDENTITY,
    business_date date        NOT NULL,
    source        text        NOT NULL CHECK (source IN ('INTERNAL', 'NPCI', 'BANK')),
    file_id       bigint REFERENCES statement_files (id),
    line_no       int,
    txn_ref       text,
    rrn           text CHECK (rrn ~ '^[0-9]{12}$'),
    amount_paise  bigint      NOT NULL CHECK (amount_paise > 0),
    payer_vpa     text,
    status        text        NOT NULL,
    txn_at        timestamptz NOT NULL,
    group_id      bigint,
    match_method  text CHECK (match_method IN ('TXN_REF', 'RRN', 'FUZZY', 'ORPHAN')),
    raw           text,
    PRIMARY KEY (business_date, id),
    CONSTRAINT recon_entries_external_has_file CHECK ((source = 'INTERNAL') = (file_id IS NULL))
) PARTITION BY RANGE (business_date);

-- Unique indexes on a partitioned table must contain the partition key.
CREATE UNIQUE INDEX recon_entries_internal_uq ON recon_entries (business_date, txn_ref) WHERE source = 'INTERNAL';
CREATE UNIQUE INDEX recon_entries_file_line_uq ON recon_entries (business_date, file_id, line_no) WHERE file_id IS NOT NULL;
CREATE INDEX recon_entries_group_idx ON recon_entries (group_id);
CREATE INDEX recon_entries_ungrouped_ref_idx ON recon_entries (txn_ref) WHERE group_id IS NULL AND source <> 'BANK';
CREATE INDEX recon_entries_ungrouped_bank_idx ON recon_entries (rrn) WHERE group_id IS NULL AND source = 'BANK';
-- Candidate lookup for bank credits that arrive without an RRN.
CREATE INDEX recon_entries_fuzzy_idx ON recon_entries (payer_vpa, amount_paise, txn_at) WHERE source = 'NPCI';

-- Creates the monthly partition that holds p_date. Idempotent and safe under concurrency.
CREATE FUNCTION ensure_recon_entries_partition(p_date date) RETURNS text
    LANGUAGE plpgsql AS
$$
DECLARE
    month_start date := date_trunc('month', p_date)::date;
    month_end   date := (date_trunc('month', p_date) + interval '1 month')::date;
    part_name   text := format('recon_entries_%s', to_char(month_start, 'YYYY_MM'));
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext(part_name));
    IF to_regclass(part_name) IS NULL THEN
        EXECUTE format('CREATE TABLE %I PARTITION OF recon_entries FOR VALUES FROM (%L) TO (%L)',
                       part_name, month_start, month_end);
    END IF;
    RETURN part_name;
END
$$;

CREATE TABLE breaks (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    group_id          bigint      NOT NULL REFERENCES recon_groups (id),
    type              text        NOT NULL,
    severity          text        NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    status            text        NOT NULL CHECK (status IN ('AUTO_RESOLVING', 'AWAITING_REVIEW', 'PENDING_APPROVAL', 'RESOLVED')),
    resolution_action text        NOT NULL,
    amount_paise      bigint      NOT NULL CHECK (amount_paise >= 0),
    -- Where the money at stake sits in the ledger while the break is open.
    funds_location    text        NOT NULL CHECK (funds_location IN ('NONE', 'SUSPENSE', 'REFUND_PAYABLE')),
    txn_ref           text,
    rrn               text,
    payer_vpa         text,
    business_date     date        NOT NULL,
    detected_at       timestamptz NOT NULL,
    -- Regulatory turnaround deadline for returning the payer's money (RBI TAT harmonisation).
    tat_deadline      date,
    resolved_at       timestamptz,
    resolution_note   text,
    version           int         NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX breaks_group_uq ON breaks (group_id);
CREATE INDEX breaks_status_idx ON breaks (status, id);
CREATE INDEX breaks_open_tat_idx ON breaks (tat_deadline) WHERE status <> 'RESOLVED';

-- Maker-checker: one person proposes a resolution, a different person approves it.
CREATE TABLE break_resolutions (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    break_id      bigint      NOT NULL REFERENCES breaks (id),
    action        text        NOT NULL CHECK (action IN ('REFUND', 'WRITE_OFF', 'ACCEPT_AS_IS')),
    note          text        NOT NULL,
    proposed_by   text        NOT NULL,
    proposed_at   timestamptz NOT NULL,
    decision      text CHECK (decision IN ('APPROVED', 'REJECTED')),
    decided_by    text,
    decided_at    timestamptz,
    decision_note text,
    CONSTRAINT break_resolutions_four_eyes CHECK (decided_by IS NULL OR decided_by <> proposed_by),
    CONSTRAINT break_resolutions_decision_complete CHECK ((decision IS NULL) = (decided_by IS NULL))
);

-- At most one open proposal per break.
CREATE UNIQUE INDEX break_resolutions_one_pending_uq ON break_resolutions (break_id) WHERE decision IS NULL;
