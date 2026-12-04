# ADR 0011 — Audit trail and operational logs

- **Status:** Accepted
- **Date:** 2026-12-01

## Context

Every movement of money already leaves an immutable trace: the transaction with who
requested it, its status history, and its journal entry (ADR 0006, ADR 0007). What does
not: who logged in or failed to, who tried an operation their role forbids, who created
a user or changed a role, who opened or suspended an account, who resolved a
reconciliation discrepancy. Until now these were only log lines, which rotate, can be
lost, and are not something an auditor can query. ADR 0005 and `docs/security.md`
planned a persistent audit trail and an `AUDIT_READ` permission for this phase.

The logs themselves also need to be useful in operations: tell which request and which
user a line belongs to, and mark the events someone should be alerted about (a payment
whose retries ran out, a reconciliation discrepancy) in a way a log platform can filter.

## Decision

1. **A new module, `audit`, stores an append-only trail** (`audit_events`, migration
   `V10`): when, what (`action`, e.g. `USER_CREATED`), on what (`resource_type`,
   `resource_id`), who (`actor_id`; `NULL` for TPS itself or an anonymous caller), the
   request (`request_id`) and a few facts (`details`, JSONB). Triggers reject `UPDATE`,
   `DELETE` and `TRUNCATE`. Ids are UUID version 7 (PostgreSQL 18's `uuidv7()`), so they
   sort by time.
2. **Modules publish an event; they do not call the audit module.** `shared.audit`
   (a new named interface) defines `AuditEvent` and `AuditAction`; each module declares
   its actions in an enum (`IdentityAuditAction`, `AccountsAuditAction`,
   `ReconciliationAuditAction`) and publishes events with Spring's
   `ApplicationEventPublisher`. The audit module listens. No business module depends on
   it, so the dependency graph stays the same (Spring Modulith verifies it).
3. **Synchronous, in the same database transaction.** The listener is a plain
   `@EventListener`: it runs in the publisher's thread and transaction. An event is
   kept if, and only if, its operation commits; a refused operation (rolled back)
   leaves none, and an event cannot be lost after its operation committed. Events
   outside a transaction (a failed login, access denied) are stored at once. If storing
   fails, the operation fails. Rejected alternatives: `@TransactionalEventListener`
   after commit (an event can be lost if the application stops in between) and Spring
   Modulith's event publication registry (an extra dependency and table for a
   guarantee the synchronous listener already gives in a monolith).
4. **What is audited.** Security: `LOGIN_SUCCEEDED`, `LOGIN_FAILED` (with the reason:
   `BAD_CREDENTIALS`, `LOCKED`, `DISABLED`), `USER_LOCKED`, `ACCESS_DENIED` (an
   authenticated user refused by a permission, with the method, path and rule, from
   Spring Security's `AuthorizationDeniedEvent`). Administration: `USER_CREATED`,
   `USER_ROLE_CHANGED`, `USER_STATUS_CHANGED`, `PASSWORD_CHANGED`,
   `ACCOUNT_HOLDER_REGISTERED`, `ACCOUNT_OPENED`, `ACCOUNT_STATUS_CHANGED`.
   Reconciliation: `RECONCILIATION_RUN_COMPLETED`, `RECONCILIATION_RUN_FAILED`,
   `RECONCILIATION_ITEM_RESOLVED`. Not audited: money movements (already in
   transactions and the ledger, not duplicated), reads, and anonymous `401`s (anyone on
   the internet can cause them; they say nothing about a user).
5. **Never secrets, minimal personal data.** No passwords, tokens or keys; a failed login
   of an unknown username does not keep the username (it may be a mistyped password);
   the document number of an account holder stays in the holder, not in the trail.
6. **Read by auditors only.** `GET /api/v1/audit-events` (`AUDIT_READ`, auditors; not
   administrators nor operators, whose actions it records), newest first, filtered by
   actor, action, resource and time.
7. **Operational logs.**
   - Every log line of a request carries its `requestId` (Phase 1) and, once the token
     is verified, the `userId` (a filter in the security chain); a background payment
     attempt carries `paymentId`, a reconciliation run `reconciliationRunId`. In the
     `prod` profile they are fields of the JSON log line (ECS).
   - Events to alert on are logged with SLF4J 2 key-value pairs and a stable `event`
     name, which become fields of the JSON line: `payment.retries_exhausted`,
     `payment.settled_from_statement`, `payment.released_unprocessed`,
     `reconciliation.run_completed`, `reconciliation.discrepancy_found`,
     `reconciliation.run_failed`.
   - Metrics (Micrometer, Prometheus) wait for the deployment phase (Phase 9), where
     there is something to scrape them.

## Consequences

- Positive: an auditor can answer "who did this, and when" for every security and
  administrative action from one place that nobody, not even an administrator, can
  edit; together with the transaction and ledger history, every change in TPS is
  attributable. Modules stay unaware of the audit module. Log platforms can filter the
  events that matter by name.
- Negative: every audited operation writes one more row in its transaction, and a
  failure to write it fails the operation (deliberately). The trail grows without
  limit; archiving old events is future work. Audit events are only as complete as the
  code that publishes them: a new administrative operation must remember to publish
  its event (the convention is in `CONTRIBUTING.md`, and the integration tests pin the
  existing ones).
