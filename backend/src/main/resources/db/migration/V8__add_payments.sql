-- V8: Payments through a payment provider (accounts, transactions and payments modules).
--
-- A PAYMENT sends money from a customer account to a beneficiary outside TPS, through a
-- provider. It is recorded and checked like any transaction, but the money moves only
-- when the provider confirms: until then the transaction is PENDING and its amount is on
-- hold, so it cannot be spent twice. See ADR 0009 and docs/payments.md.
--
--   account_holds     money of an account reserved for a pending payment (accounts)
--   payments          who is paid, through which provider, and when to ask it again
--   payment_attempts  every call to the provider and what it answered

-- ---- Holds (accounts module) -------------------------------------------------------

CREATE TABLE account_holds (
    id              UUID          PRIMARY KEY,
    account_id      UUID          NOT NULL REFERENCES accounts (id),
    -- The operation the money is reserved for. Not a foreign key on purpose: accounts
    -- does not depend on the transactions module.
    transaction_id  UUID          NOT NULL,
    amount          NUMERIC(19,2) NOT NULL,
    currency        VARCHAR(3)    NOT NULL,
    status          VARCHAR(20)   NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL,
    resolved_at     TIMESTAMPTZ,

    -- One hold per operation.
    CONSTRAINT uq_account_holds_transaction UNIQUE (transaction_id),
    CONSTRAINT ck_account_holds_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_account_holds_currency CHECK (currency IN ('HNL', 'USD')),
    CONSTRAINT ck_account_holds_status CHECK (status IN ('ACTIVE', 'CAPTURED', 'RELEASED')),
    -- resolved_at: when it was captured or released; an active hold has none.
    CONSTRAINT ck_account_holds_resolved CHECK ((status = 'ACTIVE') = (resolved_at IS NULL))
);

COMMENT ON TABLE account_holds IS
    'Money reserved for a pending operation: still in the ledger balance, not available. Never deleted';
COMMENT ON COLUMN account_holds.status IS
    'ACTIVE (reserved), CAPTURED (the operation completed: the money left), RELEASED (it did not)';

-- The available balance sums the active holds of an account.
CREATE INDEX ix_account_holds_active ON account_holds (account_id) WHERE status = 'ACTIVE';

-- A hold ends exactly once (ACTIVE -> CAPTURED or RELEASED) and nothing else changes.
CREATE FUNCTION tps_guard_account_hold_update() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id
        OR NEW.account_id IS DISTINCT FROM OLD.account_id
        OR NEW.transaction_id IS DISTINCT FROM OLD.transaction_id
        OR NEW.amount IS DISTINCT FROM OLD.amount
        OR NEW.currency IS DISTINCT FROM OLD.currency
        OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'Hold % cannot change', OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status <> 'ACTIVE' OR NEW.status NOT IN ('CAPTURED', 'RELEASED') THEN
        RAISE EXCEPTION 'Hold % is % and cannot become %', OLD.id, OLD.status, NEW.status
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

COMMENT ON FUNCTION tps_guard_account_hold_update() IS
    'A hold only changes from ACTIVE to CAPTURED or RELEASED, once';

CREATE TRIGGER trg_account_holds_guard_update
    BEFORE UPDATE ON account_holds
    FOR EACH ROW EXECUTE FUNCTION tps_guard_account_hold_update();
CREATE TRIGGER trg_account_holds_no_delete
    BEFORE DELETE ON account_holds
    FOR EACH ROW EXECUTE FUNCTION tps_reject_modification();
CREATE TRIGGER trg_account_holds_no_truncate
    BEFORE TRUNCATE ON account_holds
    FOR EACH STATEMENT EXECUTE FUNCTION tps_reject_modification();

-- ---- The PAYMENT type (transactions module) ------------------------------------------

ALTER TABLE transactions DROP CONSTRAINT ck_transactions_type;
ALTER TABLE transactions ADD CONSTRAINT ck_transactions_type
    CHECK (type IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER', 'REVERSAL', 'PAYMENT'));

-- A payment, like a withdrawal, only debits: the money leaves TPS.
ALTER TABLE transactions DROP CONSTRAINT ck_transactions_accounts;
ALTER TABLE transactions ADD CONSTRAINT ck_transactions_accounts CHECK (
    (type = 'DEPOSIT' AND source_account_id IS NULL AND destination_account_id IS NOT NULL)
    OR (type IN ('WITHDRAWAL', 'PAYMENT') AND source_account_id IS NOT NULL
        AND destination_account_id IS NULL)
    OR (type = 'TRANSFER' AND source_account_id IS NOT NULL AND destination_account_id IS NOT NULL
        AND source_account_id <> destination_account_id)
    OR (type = 'REVERSAL' AND (source_account_id IS NOT NULL OR destination_account_id IS NOT NULL)
        AND source_account_id IS DISTINCT FROM destination_account_id));

-- Only a payment waits for a provider (PENDING) or fails at it (FAILED); a payment is
-- never reversed (undoing it is a refund at the provider).
ALTER TABLE transactions ADD CONSTRAINT ck_transactions_payment_statuses CHECK (
    (type = 'PAYMENT' OR status NOT IN ('PENDING', 'FAILED'))
    AND (type <> 'PAYMENT' OR status <> 'REVERSED'));

-- ---- Payments (payments module) -------------------------------------------------------

CREATE TABLE payments (
    -- One payment per PAYMENT transaction; also its reference at the provider.
    transaction_id       UUID         PRIMARY KEY REFERENCES transactions (id),
    beneficiary_name     VARCHAR(100) NOT NULL,
    beneficiary_account  VARCHAR(34)  NOT NULL,
    provider             VARCHAR(30)  NOT NULL,
    provider_reference   VARCHAR(64),
    provider_code        VARCHAR(50),
    attempts             INTEGER      NOT NULL DEFAULT 0,
    next_attempt_at      TIMESTAMPTZ,
    retries_exhausted    BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at           TIMESTAMPTZ  NOT NULL,
    updated_at           TIMESTAMPTZ  NOT NULL,
    version              BIGINT       NOT NULL DEFAULT 0,

    -- The provider's id of a payment belongs to one payment only.
    CONSTRAINT uq_payments_provider_reference UNIQUE (provider, provider_reference),
    CONSTRAINT ck_payments_beneficiary_name CHECK (btrim(beneficiary_name) <> ''),
    CONSTRAINT ck_payments_beneficiary_account CHECK (beneficiary_account ~ '^[A-Z0-9]{4,34}$'),
    CONSTRAINT ck_payments_attempts CHECK (attempts >= 0),
    -- A payment whose retries ran out is not scheduled any more.
    CONSTRAINT ck_payments_retries_exhausted CHECK (NOT (retries_exhausted AND next_attempt_at IS NOT NULL))
);

COMMENT ON TABLE payments IS
    'Payments to beneficiaries outside TPS: the beneficiary, the provider and the retries. Never deleted';
COMMENT ON COLUMN payments.provider_reference IS 'The provider''s own id of the payment, once it gave one';
COMMENT ON COLUMN payments.provider_code IS 'The provider''s reason of a decline or a failure';
COMMENT ON COLUMN payments.next_attempt_at IS
    'When the provider is asked (again); NULL once the payment has its final answer or its retries ran out';
COMMENT ON COLUMN payments.retries_exhausted IS
    'The provider never gave a final answer: the money stays on hold until it is resolved';
COMMENT ON COLUMN payments.version IS 'Optimistic locking version (JPA @Version)';

-- The worker takes the payments due, oldest first.
CREATE INDEX ix_payments_due ON payments (next_attempt_at) WHERE next_attempt_at IS NOT NULL;

-- Who is paid and through which provider never changes.
CREATE FUNCTION tps_guard_payment_update() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.transaction_id IS DISTINCT FROM OLD.transaction_id
        OR NEW.beneficiary_name IS DISTINCT FROM OLD.beneficiary_name
        OR NEW.beneficiary_account IS DISTINCT FROM OLD.beneficiary_account
        OR NEW.provider IS DISTINCT FROM OLD.provider
        OR NEW.created_at IS DISTINCT FROM OLD.created_at
        OR NEW.attempts < OLD.attempts THEN
        RAISE EXCEPTION 'The request of payment % cannot change', OLD.transaction_id
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

COMMENT ON FUNCTION tps_guard_payment_update() IS
    'Rejects changes to who is paid, through which provider, and fewer attempts than before';

CREATE TRIGGER trg_payments_guard_update
    BEFORE UPDATE ON payments
    FOR EACH ROW EXECUTE FUNCTION tps_guard_payment_update();
CREATE TRIGGER trg_payments_no_delete
    BEFORE DELETE ON payments
    FOR EACH ROW EXECUTE FUNCTION tps_reject_modification();
CREATE TRIGGER trg_payments_no_truncate
    BEFORE TRUNCATE ON payments
    FOR EACH STATEMENT EXECUTE FUNCTION tps_reject_modification();

-- ---- Calls to the provider (payments module) -------------------------------------------

CREATE TABLE payment_attempts (
    id              UUID         PRIMARY KEY,
    transaction_id  UUID         NOT NULL REFERENCES payments (transaction_id),
    attempt_number  INTEGER      NOT NULL,
    started_at      TIMESTAMPTZ  NOT NULL,
    duration_ms     BIGINT       NOT NULL,
    outcome         VARCHAR(20)  NOT NULL,
    http_status     INTEGER,
    code            VARCHAR(50),
    detail          VARCHAR(255),

    CONSTRAINT uq_payment_attempts_number UNIQUE (transaction_id, attempt_number),
    CONSTRAINT ck_payment_attempts_number CHECK (attempt_number > 0),
    CONSTRAINT ck_payment_attempts_duration CHECK (duration_ms >= 0),
    CONSTRAINT ck_payment_attempts_outcome
        CHECK (outcome IN ('APPROVED', 'DECLINED', 'PENDING', 'FAILED', 'UNKNOWN')),
    CONSTRAINT ck_payment_attempts_http_status CHECK (http_status IS NULL OR http_status BETWEEN 100 AND 599),
    -- A decline, a failure or a missing answer always says why.
    CONSTRAINT ck_payment_attempts_code
        CHECK (outcome IN ('APPROVED', 'PENDING') OR code IS NOT NULL)
);

COMMENT ON TABLE payment_attempts IS
    'Every call to the provider for a payment, and what it answered. Immutable';
COMMENT ON COLUMN payment_attempts.http_status IS 'HTTP status of the answer; NULL if there was none (timeout)';
COMMENT ON COLUMN payment_attempts.code IS
    'The provider''s reason, or why there was no answer (e.g. TIMEOUT)';

CREATE TRIGGER trg_payment_attempts_immutable
    BEFORE UPDATE OR DELETE ON payment_attempts
    FOR EACH ROW EXECUTE FUNCTION tps_reject_modification();
CREATE TRIGGER trg_payment_attempts_no_truncate
    BEFORE TRUNCATE ON payment_attempts
    FOR EACH STATEMENT EXECUTE FUNCTION tps_reject_modification();
