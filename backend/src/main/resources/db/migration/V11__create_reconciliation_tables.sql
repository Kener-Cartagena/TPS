-- V11: Reconciliation of payments with the provider's statements (reconciliation module).
--
-- A reconciliation run compares, for one day, the payments TPS sent to a provider with
-- the provider's statement of that day: the statement is kept as it was read, and every
-- payment reference gets one result (matched, settled from the statement, or a
-- discrepancy for a person to review). Runs are history: a day can be reconciled again,
-- and the newer run supersedes the older. See ADR 0010 and docs/reconciliation.md.
--
--   reconciliation_runs             one reconciliation of one day
--   reconciliation_statement_lines  the provider's statement, as read by the run
--   reconciliation_items            the result of each payment reference

-- ---- Runs ---------------------------------------------------------------------------

CREATE TABLE reconciliation_runs (
    id                  UUID          PRIMARY KEY,
    provider            VARCHAR(30)   NOT NULL,
    business_date       DATE          NOT NULL,
    status              VARCHAR(20)   NOT NULL,
    -- Whether the statement covers the whole day (the day was over when it was read);
    -- NULL until the statement is read.
    statement_complete  BOOLEAN,
    statement_lines     INTEGER       NOT NULL DEFAULT 0,
    tps_payments        INTEGER       NOT NULL DEFAULT 0,
    matched             INTEGER       NOT NULL DEFAULT 0,
    settled             INTEGER       NOT NULL DEFAULT 0,
    discrepancies       INTEGER       NOT NULL DEFAULT 0,
    failure_reason      VARCHAR(255),
    -- The newer run of the same day that replaces this one in the reports.
    superseded_by       UUID          REFERENCES reconciliation_runs (id),
    -- NULL for a scheduled run.
    started_by          UUID,
    started_at          TIMESTAMPTZ   NOT NULL,
    finished_at         TIMESTAMPTZ,
    version             BIGINT        NOT NULL DEFAULT 0,

    CONSTRAINT ck_reconciliation_runs_status CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_reconciliation_runs_finished CHECK ((status = 'RUNNING') = (finished_at IS NULL)),
    CONSTRAINT ck_reconciliation_runs_failure CHECK ((status = 'FAILED') = (failure_reason IS NOT NULL)),
    CONSTRAINT ck_reconciliation_runs_counts CHECK (statement_lines >= 0 AND tps_payments >= 0
        AND matched >= 0 AND settled >= 0 AND discrepancies >= 0),
    CONSTRAINT ck_reconciliation_runs_superseded CHECK (superseded_by IS NULL OR status = 'COMPLETED')
);

COMMENT ON TABLE reconciliation_runs IS
    'Reconciliations of one day of payments with the provider''s statement. Never deleted';
COMMENT ON COLUMN reconciliation_runs.settled IS
    'Pending payments settled with the final status shown by the statement';
COMMENT ON COLUMN reconciliation_runs.discrepancies IS
    'Results that are discrepancies: open, or resolved by a person in an earlier run of the same day';

-- One run at a time per provider and day.
CREATE UNIQUE INDEX uq_reconciliation_runs_running
    ON reconciliation_runs (provider, business_date) WHERE status = 'RUNNING';
CREATE INDEX ix_reconciliation_runs_date ON reconciliation_runs (business_date DESC, started_at DESC);

-- Who ran which day, and when, never changes. A run ends once (RUNNING -> COMPLETED or
-- FAILED); after that, only a newer run may supersede it, once.
CREATE FUNCTION tps_guard_reconciliation_run_update() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id
        OR NEW.provider IS DISTINCT FROM OLD.provider
        OR NEW.business_date IS DISTINCT FROM OLD.business_date
        OR NEW.started_by IS DISTINCT FROM OLD.started_by
        OR NEW.started_at IS DISTINCT FROM OLD.started_at THEN
        RAISE EXCEPTION 'Reconciliation run % cannot change', OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status <> 'RUNNING' AND (
        NEW.status IS DISTINCT FROM OLD.status
        OR NEW.statement_complete IS DISTINCT FROM OLD.statement_complete
        OR NEW.statement_lines IS DISTINCT FROM OLD.statement_lines
        OR NEW.tps_payments IS DISTINCT FROM OLD.tps_payments
        OR NEW.matched IS DISTINCT FROM OLD.matched
        OR NEW.settled IS DISTINCT FROM OLD.settled
        OR NEW.discrepancies IS DISTINCT FROM OLD.discrepancies
        OR NEW.failure_reason IS DISTINCT FROM OLD.failure_reason
        OR NEW.finished_at IS DISTINCT FROM OLD.finished_at
        OR (OLD.superseded_by IS NOT NULL AND NEW.superseded_by IS DISTINCT FROM OLD.superseded_by)) THEN
        RAISE EXCEPTION 'Reconciliation run % is % and cannot change', OLD.id, OLD.status
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

COMMENT ON FUNCTION tps_guard_reconciliation_run_update() IS
    'A run ends once; a finished run only gets superseded, once';

CREATE TRIGGER trg_reconciliation_runs_guard_update
    BEFORE UPDATE ON reconciliation_runs
    FOR EACH ROW EXECUTE FUNCTION tps_guard_reconciliation_run_update();
CREATE TRIGGER trg_reconciliation_runs_no_delete
    BEFORE DELETE ON reconciliation_runs
    FOR EACH ROW EXECUTE FUNCTION tps_reject_modification();
CREATE TRIGGER trg_reconciliation_runs_no_truncate
    BEFORE TRUNCATE ON reconciliation_runs
    FOR EACH STATEMENT EXECUTE FUNCTION tps_reject_modification();

-- ---- The provider's statement, as read --------------------------------------------------

CREATE TABLE reconciliation_statement_lines (
    id                   UUID           PRIMARY KEY,
    run_id               UUID           NOT NULL REFERENCES reconciliation_runs (id),
    line_number          INTEGER        NOT NULL,
    provider_payment_id  VARCHAR(64)    NOT NULL,
    -- The client's reference: for TPS, the payment's id (also its transaction's id).
    reference            VARCHAR(64)    NOT NULL,
    amount               NUMERIC(19,2)  NOT NULL,
    -- The provider's data, kept as it came: not limited to the currencies TPS uses.
    currency             VARCHAR(3)     NOT NULL,
    status               VARCHAR(20)    NOT NULL,
    reason_code          VARCHAR(50),
    received_at          TIMESTAMPTZ    NOT NULL,

    CONSTRAINT uq_reconciliation_statement_lines_number UNIQUE (run_id, line_number),
    CONSTRAINT ck_reconciliation_statement_lines_number CHECK (line_number > 0)
);

COMMENT ON TABLE reconciliation_statement_lines IS
    'The provider''s statement read by each run, line by line, as it came. Immutable';

CREATE INDEX ix_reconciliation_statement_lines_reference ON reconciliation_statement_lines (run_id, reference);

CREATE TRIGGER trg_reconciliation_statement_lines_immutable
    BEFORE UPDATE OR DELETE ON reconciliation_statement_lines
    FOR EACH ROW EXECUTE FUNCTION tps_reject_modification();
CREATE TRIGGER trg_reconciliation_statement_lines_no_truncate
    BEFORE TRUNCATE ON reconciliation_statement_lines
    FOR EACH STATEMENT EXECUTE FUNCTION tps_reject_modification();

-- ---- Results ----------------------------------------------------------------------------

CREATE TABLE reconciliation_items (
    id                       UUID           PRIMARY KEY,
    run_id                   UUID           NOT NULL REFERENCES reconciliation_runs (id),
    reference                VARCHAR(64)    NOT NULL,
    -- The TPS payment with this reference; NULL if TPS has none (MISSING_IN_TPS).
    payment_id               UUID           REFERENCES payments (transaction_id),
    outcome                  VARCHAR(30)    NOT NULL,
    review_status            VARCHAR(20)    NOT NULL,
    -- What TPS has (after the run settled it, if it did).
    tps_status               VARCHAR(20),
    tps_amount               NUMERIC(19,2),
    tps_currency             VARCHAR(3),
    -- What the statement says (its first line, if it has several).
    provider_payment_id      VARCHAR(64),
    provider_status          VARCHAR(20),
    provider_amount          NUMERIC(19,2),
    provider_currency        VARCHAR(3),
    statement_lines          INTEGER        NOT NULL,
    detail                   VARCHAR(255)   NOT NULL,
    -- How a person resolved it.
    resolution               VARCHAR(30),
    resolution_note          VARCHAR(500),
    resolved_by              UUID,
    resolved_at              TIMESTAMPTZ,
    -- The item of an earlier run of the same day whose resolution this one keeps.
    resolution_carried_from  UUID           REFERENCES reconciliation_items (id),
    created_at               TIMESTAMPTZ    NOT NULL,
    version                  BIGINT         NOT NULL DEFAULT 0,

    CONSTRAINT uq_reconciliation_items_reference UNIQUE (run_id, reference),
    CONSTRAINT ck_reconciliation_items_outcome CHECK (outcome IN ('MATCHED', 'SETTLED_FROM_STATEMENT',
        'PENDING_AT_PROVIDER', 'MISSING_AT_PROVIDER', 'MISSING_IN_TPS', 'AMOUNT_MISMATCH', 'STATUS_MISMATCH',
        'DUPLICATE_AT_PROVIDER')),
    CONSTRAINT ck_reconciliation_items_review CHECK (review_status IN ('NOT_REQUIRED', 'OPEN', 'RESOLVED')),
    CONSTRAINT ck_reconciliation_items_resolution CHECK (resolution IN ('ACKNOWLEDGED', 'PAYMENT_RELEASED')),
    -- Resolved if, and only if, it has a resolution, with its note, author and time.
    CONSTRAINT ck_reconciliation_items_resolved CHECK ((review_status = 'RESOLVED') = (resolution IS NOT NULL)
        AND (resolution IS NULL) = (resolution_note IS NULL)
        AND (resolution IS NULL) = (resolved_by IS NULL)
        AND (resolution IS NULL) = (resolved_at IS NULL)),
    CONSTRAINT ck_reconciliation_items_statement_lines CHECK (statement_lines >= 0),
    -- Only a payment the provider never had can have its money released.
    CONSTRAINT ck_reconciliation_items_release CHECK (resolution IS DISTINCT FROM 'PAYMENT_RELEASED'
        OR (outcome = 'MISSING_AT_PROVIDER' AND payment_id IS NOT NULL))
);

COMMENT ON TABLE reconciliation_items IS
    'The result of each payment reference in a run; only the review of an open one changes. Never deleted';
COMMENT ON COLUMN reconciliation_items.review_status IS
    'NOT_REQUIRED (nothing to do), OPEN (a discrepancy a person must review), RESOLVED';

CREATE INDEX ix_reconciliation_items_open ON reconciliation_items (run_id) WHERE review_status = 'OPEN';
CREATE INDEX ix_reconciliation_items_payment ON reconciliation_items (payment_id);

-- The result itself never changes; an open item is resolved once, and nothing else.
CREATE FUNCTION tps_guard_reconciliation_item_update() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id
        OR NEW.run_id IS DISTINCT FROM OLD.run_id
        OR NEW.reference IS DISTINCT FROM OLD.reference
        OR NEW.payment_id IS DISTINCT FROM OLD.payment_id
        OR NEW.outcome IS DISTINCT FROM OLD.outcome
        OR NEW.tps_status IS DISTINCT FROM OLD.tps_status
        OR NEW.tps_amount IS DISTINCT FROM OLD.tps_amount
        OR NEW.tps_currency IS DISTINCT FROM OLD.tps_currency
        OR NEW.provider_payment_id IS DISTINCT FROM OLD.provider_payment_id
        OR NEW.provider_status IS DISTINCT FROM OLD.provider_status
        OR NEW.provider_amount IS DISTINCT FROM OLD.provider_amount
        OR NEW.provider_currency IS DISTINCT FROM OLD.provider_currency
        OR NEW.statement_lines IS DISTINCT FROM OLD.statement_lines
        OR NEW.detail IS DISTINCT FROM OLD.detail
        OR NEW.resolution_carried_from IS DISTINCT FROM OLD.resolution_carried_from
        OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'The result of reconciliation item % cannot change', OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.review_status IS DISTINCT FROM OLD.review_status
        AND NOT (OLD.review_status = 'OPEN' AND NEW.review_status = 'RESOLVED') THEN
        RAISE EXCEPTION 'Reconciliation item % is % and cannot become %', OLD.id, OLD.review_status,
            NEW.review_status
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.review_status <> 'OPEN' AND (NEW.resolution IS DISTINCT FROM OLD.resolution
        OR NEW.resolution_note IS DISTINCT FROM OLD.resolution_note
        OR NEW.resolved_by IS DISTINCT FROM OLD.resolved_by
        OR NEW.resolved_at IS DISTINCT FROM OLD.resolved_at) THEN
        RAISE EXCEPTION 'Reconciliation item % is already %', OLD.id, OLD.review_status
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

COMMENT ON FUNCTION tps_guard_reconciliation_item_update() IS
    'Only the review of an open item changes, once: OPEN -> RESOLVED';

CREATE TRIGGER trg_reconciliation_items_guard_update
    BEFORE UPDATE ON reconciliation_items
    FOR EACH ROW EXECUTE FUNCTION tps_guard_reconciliation_item_update();
CREATE TRIGGER trg_reconciliation_items_no_delete
    BEFORE DELETE ON reconciliation_items
    FOR EACH ROW EXECUTE FUNCTION tps_reject_modification();
CREATE TRIGGER trg_reconciliation_items_no_truncate
    BEFORE TRUNCATE ON reconciliation_items
    FOR EACH STATEMENT EXECUTE FUNCTION tps_reject_modification();

-- ---- The simulated provider (simulator module) ------------------------------------------

-- Its daily statement lists the payments received on a day.
CREATE INDEX ix_simulator_payments_created_at ON simulator_payments (created_at);
