-- Transactional outbox: events are written in the same transaction as the state change that caused them.
CREATE TABLE outbox_events (
    id              uuid PRIMARY KEY,
    aggregate_type  text        NOT NULL,
    aggregate_id    text        NOT NULL,
    event_type      text        NOT NULL,
    payload         jsonb       NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    published_at    timestamptz,
    attempts        int         NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    last_error      text
);

CREATE INDEX outbox_events_unpublished_idx ON outbox_events (next_attempt_at, id) WHERE published_at IS NULL;

CREATE TABLE job_runs (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    job_type     text        NOT NULL,
    job_key      text        NOT NULL,
    status       text        NOT NULL CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED')),
    checkpoint   jsonb       NOT NULL DEFAULT '{}',
    stats        jsonb       NOT NULL DEFAULT '{}',
    attempt      int         NOT NULL DEFAULT 1,
    started_at   timestamptz NOT NULL,
    heartbeat_at timestamptz NOT NULL,
    finished_at  timestamptz,
    error        text
);

CREATE UNIQUE INDEX job_runs_one_running_uq ON job_runs (job_type, job_key) WHERE status = 'RUNNING';
CREATE INDEX job_runs_key_idx ON job_runs (job_type, job_key, id DESC);

-- Row-level audit written by triggers, so no code path (including manual SQL) can skip it.
-- The application tags each transaction with the acting user via set_config('app.actor', ..., true).
CREATE TABLE audit_log (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    table_name text        NOT NULL,
    row_id     text        NOT NULL,
    operation  text        NOT NULL,
    actor      text        NOT NULL,
    changed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    tx_id      bigint      NOT NULL DEFAULT txid_current(),
    old_values jsonb,
    new_values jsonb
);

CREATE INDEX audit_log_row_idx ON audit_log (table_name, row_id, id);

CREATE FUNCTION audit_row_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    old_doc jsonb := CASE WHEN TG_OP <> 'INSERT' THEN to_jsonb(OLD) END;
    new_doc jsonb := CASE WHEN TG_OP <> 'DELETE' THEN to_jsonb(NEW) END;
    changed_old jsonb;
    changed_new jsonb;
BEGIN
    IF TG_OP = 'UPDATE' THEN
        -- Store only the columns that actually changed.
        SELECT jsonb_object_agg(n.key, o.value), jsonb_object_agg(n.key, n.value)
        INTO changed_old, changed_new
        FROM jsonb_each(new_doc) n
                 JOIN jsonb_each(old_doc) o USING (key)
        WHERE n.value IS DISTINCT FROM o.value;
    ELSE
        changed_old := old_doc;
        changed_new := new_doc;
    END IF;

    INSERT INTO audit_log (table_name, row_id, operation, actor, old_values, new_values)
    VALUES (TG_TABLE_NAME,
            coalesce(new_doc ->> 'id', old_doc ->> 'id'),
            TG_OP,
            coalesce(nullif(current_setting('app.actor', true), ''), 'db:' || current_user),
            changed_old,
            changed_new);
    RETURN NULL;
END
$$;

CREATE TRIGGER payments_audit
    AFTER UPDATE ON payments
    FOR EACH ROW
    WHEN (OLD.status IS DISTINCT FROM NEW.status OR OLD.rrn IS DISTINCT FROM NEW.rrn)
EXECUTE FUNCTION audit_row_change();

CREATE TRIGGER breaks_audit
    AFTER INSERT OR UPDATE ON breaks
    FOR EACH ROW EXECUTE FUNCTION audit_row_change();

CREATE TRIGGER break_resolutions_audit
    AFTER INSERT OR UPDATE ON break_resolutions
    FOR EACH ROW EXECUTE FUNCTION audit_row_change();

-- Lease claims and heartbeats are not audited; only status transitions are.
CREATE TRIGGER refunds_audit_insert
    AFTER INSERT ON refunds
    FOR EACH ROW EXECUTE FUNCTION audit_row_change();

CREATE TRIGGER refunds_audit_status
    AFTER UPDATE ON refunds
    FOR EACH ROW
    WHEN (OLD.status IS DISTINCT FROM NEW.status)
EXECUTE FUNCTION audit_row_change();
