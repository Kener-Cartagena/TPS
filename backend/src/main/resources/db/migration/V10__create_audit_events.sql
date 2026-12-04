-- V10: The audit trail (audit module).
--
-- Who did what, and when, outside the books: logins, access denied, changes to users and
-- accounts, reconciliations. Money movements are not repeated here: every transaction
-- already keeps who requested it and its immutable status history, and the ledger its
-- journal entries. Events are only ever added. See ADR 0011 and docs/security.md.

CREATE TABLE audit_events (
    -- Time-ordered (UUID version 7), so the newest events are also the highest ids.
    id             UUID         PRIMARY KEY DEFAULT uuidv7(),
    occurred_at    TIMESTAMPTZ  NOT NULL,
    action         VARCHAR(60)  NOT NULL,
    resource_type  VARCHAR(40)  NOT NULL,
    -- The id of the resource it happened to; NULL if there is none (e.g. a failed login
    -- of an unknown username). Not a foreign key: events outlive any table they refer to.
    resource_id    VARCHAR(64),
    -- The user who did it; NULL for TPS itself (a scheduled task) or an anonymous caller.
    actor_id       UUID,
    -- The X-Request-Id of the request it happened in; NULL outside a request.
    request_id     VARCHAR(64),
    details        JSONB        NOT NULL DEFAULT '{}',

    CONSTRAINT ck_audit_events_action CHECK (action ~ '^[A-Z][A-Z0-9_]*$'),
    CONSTRAINT ck_audit_events_resource_type CHECK (resource_type ~ '^[A-Z][A-Z0-9_]*$'),
    CONSTRAINT ck_audit_events_details CHECK (jsonb_typeof(details) = 'object')
);

COMMENT ON TABLE audit_events IS
    'Audit trail: security and administrative events, newest last. Append-only';
COMMENT ON COLUMN audit_events.action IS 'What happened, e.g. USER_CREATED, LOGIN_FAILED, ACCESS_DENIED';
COMMENT ON COLUMN audit_events.resource_type IS 'The kind of resource, e.g. USER, ACCOUNT, RECONCILIATION_RUN';
COMMENT ON COLUMN audit_events.details IS 'A few facts that explain the event; never secrets';

-- The trail is read newest first, by actor, by resource, or by action.
CREATE INDEX ix_audit_events_occurred_at ON audit_events (occurred_at DESC);
CREATE INDEX ix_audit_events_actor ON audit_events (actor_id, occurred_at DESC);
CREATE INDEX ix_audit_events_resource ON audit_events (resource_type, resource_id, occurred_at DESC);
CREATE INDEX ix_audit_events_action ON audit_events (action, occurred_at DESC);

-- Append-only: an audit trail that can be edited proves nothing.
CREATE TRIGGER trg_audit_events_immutable
    BEFORE UPDATE OR DELETE ON audit_events
    FOR EACH ROW EXECUTE FUNCTION tps_reject_modification();
CREATE TRIGGER trg_audit_events_no_truncate
    BEFORE TRUNCATE ON audit_events
    FOR EACH STATEMENT EXECUTE FUNCTION tps_reject_modification();
