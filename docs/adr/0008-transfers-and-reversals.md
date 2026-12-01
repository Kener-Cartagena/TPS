# ADR 0008 — Internal transfers and reversals

- **Status:** Accepted
- **Date:** 2026-11-30

## Context

Phase 4 built the transaction engine (ADR 0007) with two operations against the
settlement account: cash deposits and withdrawals. Phase 5 completes the internal
operations:

- **transfers** between two customer accounts, where the debit and the credit must
  never happen one without the other;
- **reversals**: the correction of a completed operation (a deposit registered twice,
  a transfer to the wrong account). Financial history must never be silently erased or
  overwritten, a transaction must never be reversed twice, and a reversal must never
  overdraw an account.

Both must keep every guarantee of the engine: idempotent retries, recorded rejections,
one database transaction per operation, and no deadlocks.

## Decision

1. **Scope.** Transfers between customer accounts of the same currency, and reversals
   of completed deposits, withdrawals and transfers. Not in scope: reversing a
   reversal, partial reversals, currency exchange, fees; refunds of payments belong to
   Phase 6.
2. **Transfers are a new type with its own handler.** `TRANSFER` debits the source
   customer account and credits the destination customer account in one journal
   entry; the settlement account is not involved (the money TPS holds does not
   change). Both accounts go through the same status and currency rules as Phase 4,
   and the source through the funds rule. A transfer from an account to itself is a
   malformed request (`400 VALIDATION_FAILED`), not an operation to record. Endpoint:
   `POST /api/v1/transfers`, permission `TRANSFER_EXECUTE`, `Idempotency-Key` required.
3. **A reversal is a transaction of its own.** `REVERSAL` has its own idempotency key,
   status history and journal entry, which moves the original's amount back: its
   accounts are the original's, swapped, and a side without a customer account is the
   settlement account, as for deposits and withdrawals. It points to its original
   (`reversed_transaction_id`). When it completes, the original changes
   `COMPLETED → REVERSED` in the same database transaction, and **keeps its own journal
   entry**: the ledger shows both movements, so no history is lost. The alternative,
   marking the original entry as void, would break the ledger's immutability
   (ADR 0006) and hide what happened.
4. **API.** `POST /api/v1/transactions/{id}/reversals` with a required `reason`
   (1 to 200 characters, stored as the reversal's description and shown on
   statements), permission `REVERSAL_EXECUTE`, `Idempotency-Key` required.
   `GET /api/v1/transactions/{id}/reversals` (`TRANSACTION_READ`) lists every attempt,
   completed or rejected, oldest first. A sub-resource of the transaction, because a
   reversal does not exist without it.
5. **Rules of a reversal**, each a recorded `REJECTED` reversal with a `422`, like any
   other rule:
   - the original does not exist: `404 TRANSACTION_NOT_FOUND`, nothing recorded;
   - the original is already `REVERSED`: `TRANSACTION_ALREADY_REVERSED`;
   - the original is `REJECTED` (or `FAILED`), or is itself a reversal:
     `TRANSACTION_NOT_REVERSIBLE`;
   - the accounts must be `ACTIVE` (`ACCOUNT_SUSPENDED`, `ACCOUNT_CLOSED`): an account
     under investigation is frozen for corrections too, until it is reactivated;
   - the account debited now must have the funds (`INSUFFICIENT_FUNDS`): a deposit
     whose money was already spent cannot be reversed until the funds are back. A
     reversal never overdraws.

   The rules of the type are checked first, so the most fundamental refusal is
   reported.
6. **A transaction is reversed at most once**, guarded three times:
   1. the idempotency key: the same client retrying gets the same reversal;
   2. the original is locked (`SELECT ... FOR UPDATE`) before its status is read: two
      reversals of the same transaction, with different keys or by different operators,
      run one after the other, and the second finds it `REVERSED`;
   3. in the database, a partial unique index allows one `COMPLETED` reversal per
      original (`uq_transactions_completed_reversal`), and any number of rejected
      attempts.
7. **The global lock order grows by one step:** customer accounts (`FOR SHARE`, by id),
   the operation's own transaction row (insert, unique key), the rows its type's rules
   need (a reversal's original, `FOR UPDATE`), then ledger accounts (`FOR UPDATE`, by
   id). Every operation follows it, so no cycle can form; a transfer `A → B` and one
   `B → A` lock the same accounts in the same order.
8. **The engine gains two optional hooks, not branches.** `OperationHandler` gets
   `checkTypeRules` (before the ledger lock; a reversal checks its original there) and
   `onCompleted` (a reversal marks its original `REVERSED`), both no-ops by default.
   `TransactionType` declares the accounts each type accepts and whether it is
   reversible. The processor has no `if (type == ...)`: a new type is still a new
   handler (ADR 0007).
9. **Fingerprints stay compatible.** The original's id is added to the request
   fingerprint only for reversals, so deposits and withdrawals keep exactly the
   fingerprint Phase 4 stored: a retry sent across the upgrade is still recognized.
10. **Retries show the current state.** A retry of a request answers with its
    transaction as it is now: a deposit reversed since is `201` with status
    `REVERSED`. The outcome of the request (it completed) has not changed; the body
    tells the client what happened afterwards.
11. **Segregation of duties for reversals is deferred.** Any operator may reverse any
    transaction, including their own. A four-eyes rule (a different user, or a
    supervisor role, approves the reversal) is a planned improvement after v1: it needs
    a pending-approval state and a second role, and would complicate every test and
    demo of this phase. Every reversal records who requested it and why.
12. **The database guards the same rules** (migration `V7`): the accounts of each type,
    a reversal always with its original and reason and never pointing to itself, a
    reversal never `REVERSED`, one completed reversal per original, and the original of
    a reversal never changes (the update guard of `V6`, replaced).

## Consequences

- Positive: corrections are explicit, auditable transactions; the ledger shows the
  original movement and its reversal, and both are traceable to who asked and why.
  Duplicate reversals are impossible by construction, in the application and in the
  database. Transfers are atomic and do not touch the settlement account. The engine
  stayed closed for modification: transfers and reversals are handlers.
- Negative: a reversal can be refused for reasons outside the operator's control (the
  money was spent, the account was suspended); the operator must resolve the cause
  first. Reversing a deposit that funded later operations does not undo them: each is
  reversed on its own, in the right order. The reversal of a side without a customer
  account assumes the settlement account, which is true for every type today; payments
  (Phase 6) will need their own rule. Every rejected attempt is a row, like any
  rejection (ADR 0007).
