-- V7: Transfers and reversals (transactions module).
--
-- A TRANSFER moves money between two different customer accounts. A REVERSAL undoes a
-- completed deposit, withdrawal or transfer: it is a transaction of its own, with its own
-- journal entry moving the amount back, linked to the original through
-- reversed_transaction_id; the original becomes REVERSED and keeps its journal entry. See
-- ADR 0008 and docs/transactions.md.

-- ---- The link from a reversal to its original ---------------------------------------

ALTER TABLE transactions
    ADD COLUMN reversed_transaction_id UUID REFERENCES transactions (id);

COMMENT ON COLUMN transactions.reversed_transaction_id IS
    'Transaction a REVERSAL undoes; NULL for every other type';
COMMENT ON COLUMN transactions.source_account_id IS
    'Account debited (money out); NULL for deposits and reversals of withdrawals';
COMMENT ON COLUMN transactions.destination_account_id IS
    'Account credited (money in); NULL for withdrawals and reversals of deposits';
COMMENT ON COLUMN transactions.description IS
    'Note of the client; for a REVERSAL, its reason (required)';

-- ---- Types and the accounts each one uses --------------------------------------------

ALTER TABLE transactions DROP CONSTRAINT ck_transactions_type;
ALTER TABLE transactions ADD CONSTRAINT ck_transactions_type
    CHECK (type IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER', 'REVERSAL'));

-- A deposit only credits, a withdrawal only debits, a transfer moves money between two
-- different accounts, and a reversal uses the accounts of its original, swapped.
ALTER TABLE transactions DROP CONSTRAINT ck_transactions_accounts;
ALTER TABLE transactions ADD CONSTRAINT ck_transactions_accounts CHECK (
    (type = 'DEPOSIT' AND source_account_id IS NULL AND destination_account_id IS NOT NULL)
    OR (type = 'WITHDRAWAL' AND source_account_id IS NOT NULL AND destination_account_id IS NULL)
    OR (type = 'TRANSFER' AND source_account_id IS NOT NULL AND destination_account_id IS NOT NULL
        AND source_account_id <> destination_account_id)
    OR (type = 'REVERSAL' AND (source_account_id IS NOT NULL OR destination_account_id IS NOT NULL)
        AND source_account_id IS DISTINCT FROM destination_account_id));

-- ---- Reversal rules ----------------------------------------------------------------

-- Every reversal, and only a reversal, points to its original, which is never itself, and
-- gives its reason.
ALTER TABLE transactions ADD CONSTRAINT ck_transactions_reversal CHECK (
    (type = 'REVERSAL') = (reversed_transaction_id IS NOT NULL)
    AND reversed_transaction_id IS DISTINCT FROM id
    AND (type <> 'REVERSAL' OR description IS NOT NULL));

-- A reversal cannot be reversed.
ALTER TABLE transactions ADD CONSTRAINT ck_transactions_reversal_final
    CHECK (type <> 'REVERSAL' OR status <> 'REVERSED');

-- At most one COMPLETED reversal per transaction: money is never moved back twice. Any
-- number of REJECTED attempts may exist (e.g. insufficient funds, then success).
CREATE UNIQUE INDEX uq_transactions_completed_reversal
    ON transactions (reversed_transaction_id)
    WHERE status = 'COMPLETED' AND reversed_transaction_id IS NOT NULL;

-- The reversals of a transaction, oldest first (GET /transactions/{id}/reversals).
CREATE INDEX ix_transactions_reversed_transaction
    ON transactions (reversed_transaction_id, created_at)
    WHERE reversed_transaction_id IS NOT NULL;

-- ---- The guard of V6, now also over reversed_transaction_id ---------------------------

CREATE OR REPLACE FUNCTION tps_guard_transaction_update() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id
        OR NEW.type IS DISTINCT FROM OLD.type
        OR NEW.amount IS DISTINCT FROM OLD.amount
        OR NEW.currency IS DISTINCT FROM OLD.currency
        OR NEW.source_account_id IS DISTINCT FROM OLD.source_account_id
        OR NEW.destination_account_id IS DISTINCT FROM OLD.destination_account_id
        OR NEW.reversed_transaction_id IS DISTINCT FROM OLD.reversed_transaction_id
        OR NEW.description IS DISTINCT FROM OLD.description
        OR NEW.idempotency_key IS DISTINCT FROM OLD.idempotency_key
        OR NEW.request_hash IS DISTINCT FROM OLD.request_hash
        OR NEW.created_by IS DISTINCT FROM OLD.created_by
        OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'The request of transaction % cannot change', OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status IN ('FAILED', 'REJECTED', 'REVERSED')
        OR (OLD.status = 'COMPLETED' AND NEW.status <> 'REVERSED') THEN
        RAISE EXCEPTION 'Transaction % is % and cannot change', OLD.id, OLD.status
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;
