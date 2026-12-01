-- V9: The simulated payment provider (simulator module).
--
-- A stand-in for a provider outside TPS: its own records of the payments it receives,
-- identified by the client's reference, so a retry is the same payment, never a second
-- one. Not part of TPS's books: it plays the other side. See ADR 0009 and
-- docs/payments.md.

CREATE TABLE simulator_payments (
    reference            VARCHAR(64)   PRIMARY KEY,
    payment_id           UUID          NOT NULL,
    amount               NUMERIC(19,2) NOT NULL,
    currency             VARCHAR(3)    NOT NULL,
    beneficiary_name     VARCHAR(100)  NOT NULL,
    beneficiary_account  VARCHAR(34)   NOT NULL,
    description          VARCHAR(200),
    scenario             VARCHAR(30)   NOT NULL,
    status               VARCHAR(20),
    reason_code          VARCHAR(50),
    calls                INTEGER       NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ   NOT NULL,
    updated_at           TIMESTAMPTZ   NOT NULL,
    version              BIGINT        NOT NULL DEFAULT 0,

    CONSTRAINT uq_simulator_payments_payment_id UNIQUE (payment_id),
    CONSTRAINT ck_simulator_payments_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_simulator_payments_status
        CHECK (status IS NULL OR status IN ('PENDING', 'APPROVED', 'DECLINED', 'FAILED')),
    CONSTRAINT ck_simulator_payments_calls CHECK (calls >= 0)
);

COMMENT ON TABLE simulator_payments IS
    'Payments received by the simulated provider, by the client''s reference';
COMMENT ON COLUMN simulator_payments.scenario IS
    'How the simulator answers, chosen by the last digits of the beneficiary account';
COMMENT ON COLUMN simulator_payments.status IS 'NULL while nothing was decided (the provider failed first)';
COMMENT ON COLUMN simulator_payments.calls IS 'How many times the client sent the payment';
