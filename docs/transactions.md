# Transactions

How money moves in TPS: the transaction engine, its lifecycle, idempotent retries,
transfers, reversals, and the rules that keep it consistent under concurrency. The
reasoning behind these choices is in
[ADR 0007](adr/0007-transaction-engine-and-idempotency.md) and
[ADR 0008](adr/0008-transfers-and-reversals.md); accounts and the ledger are described
in [ledger.md](ledger.md), and payments, which go through this same engine, in
[payments.md](payments.md).

## In one picture

```
 POST /deposits, /withdrawals, /transfers, /payments,
      /transactions/{id}/reversals   (Idempotency-Key)
          │
          ▼
 TransactionEngine        same key seen before? → replay the stored result
          │ new key
          ▼
 TransactionProcessor     ONE database transaction:
   1. lock_timeout 5s
   2. lock customer accounts      FOR SHARE   (accounts module)
   3. insert transaction CREATED  (unique key: a duplicate waits here)
   4. PROCESSING: rules of the type (a reversal locks its original FOR UPDATE)
   5. lock ledger accounts FOR UPDATE, check the common rules
   6a. a rule fails  → REJECTED (code)          ─┐
   6b. all rules pass → post journal entry,      │
                        COMPLETED (a reversal:   ├─ commit
                        original → REVERSED)     │
   6c. a payment     → hold the amount, PENDING ─┘  (it completes when the
                                                     provider confirms)
```

A **transaction** records one operation: what was asked (type, amount, accounts,
description), by whom, with which idempotency key, and how it ended. Transactions are
never deleted, and what was asked never changes.

| Type | Money | Journal entry |
|---|---|---|
| `DEPOSIT` | enters the destination account (cash at a branch) | debit `SETTLEMENT-<currency>`, credit the customer account |
| `WITHDRAWAL` | leaves the source account (cash at a branch) | debit the customer account, credit `SETTLEMENT-<currency>` |
| `TRANSFER` | moves from the source account to a different destination account | debit the source, credit the destination |
| `REVERSAL` | goes back the way a completed deposit, withdrawal or transfer came | the original's entry with debits and credits swapped |
| `PAYMENT` | leaves the source account to a beneficiary outside TPS, through a provider | when the provider pays: debit the customer account, credit `SETTLEMENT-<currency>` |

### Sequence: a transfer, and its retry

What happens between the client and the database, in order. A deposit or a withdrawal is
the same with one customer account; a reversal adds one step (below).

```mermaid
sequenceDiagram
    autonumber
    actor Client as Client (operator)
    participant API as TransferController
    participant Engine as TransactionEngine
    participant Accounts as accounts module
    participant Ledger as ledger module
    participant DB as PostgreSQL

    Client->>API: POST /api/v1/transfers<br/>Idempotency-Key: k1, {A → B, 300.00 HNL}
    API->>Engine: submit(transfer, k1, user)
    Engine->>DB: find transaction (user, k1)
    DB-->>Engine: none: a new operation
    Note over Engine,DB: ONE database transaction from here to the commit (lock_timeout 5 s)
    Engine->>Accounts: lockForOperation(A, B)
    Accounts->>DB: SELECT accounts FOR SHARE (ascending id)
    Engine->>DB: INSERT transaction CREATED (unique user + key)
    Engine->>Engine: PROCESSING: status, currency, A ≠ B
    Engine->>Ledger: lockForPosting(ledger accounts of A and B)
    Ledger->>DB: SELECT ledger accounts FOR UPDATE (ascending id)
    alt A has the funds
        Engine->>Ledger: post journal entry (debit A, credit B)
        Ledger->>DB: INSERT entry + postings, UPDATE balances
        Note over DB: deferred trigger: debits = credits
        Engine->>DB: transaction COMPLETED + status history
        DB-->>Engine: commit
        Engine-->>API: COMPLETED
        API-->>Client: 201 Created, Location: /transactions/{id}
    else not enough funds
        Engine->>DB: transaction REJECTED (INSUFFICIENT_FUNDS) + status history
        DB-->>Engine: commit (nothing posted)
        API-->>Client: 422 INSUFFICIENT_FUNDS, transactionId
    end

    Client->>API: the same request again (a timeout made the client unsure)
    API->>Engine: submit(transfer, k1, user)
    Engine->>DB: find transaction (user, k1)
    DB-->>Engine: found, same fingerprint (SHA-256)
    API-->>Client: the first response again + Idempotent-Replayed: true
```

A **reversal** follows the same path with one more lock: after its accounts, it locks the
original transaction (`SELECT ... FOR UPDATE`), checks that it is a completed deposit,
withdrawal or transfer not reversed yet, posts the opposite journal entry, and marks the
original `REVERSED` in the same database transaction.

## Lifecycle

```
CREATED ──→ PROCESSING ──→ COMPLETED ──→ REVERSED
  │  │          │  └─────→ REJECTED
  │  │          └────────→ FAILED
  │  └─→ PENDING ──→ PROCESSING, REJECTED, FAILED   (payments)
  └────→ REJECTED
```

| Status | Meaning |
|---|---|
| `CREATED` | Recorded and accepted for processing |
| `PENDING` | A payment waiting for its provider; its amount is on hold |
| `PROCESSING` | Being executed: accounts locked, rules being checked |
| `COMPLETED` | The money moved; `journalEntryId` is the ledger entry |
| `REJECTED` | A business rule refused it (or the provider declined a payment); no money moved; `rejectionCode` says which |
| `FAILED` | The provider will not process a payment, for a technical reason; no money moved |
| `REVERSED` | Undone by a reversal; it keeps its journal entry |

Every type except payments is processed at once: `CREATED → PROCESSING → COMPLETED`
or `→ REJECTED`, in the same database transaction. A completed deposit, withdrawal or
transfer may later become `REVERSED`; a reversal or a payment never does. A payment
goes `CREATED → PENDING` (rules checked, amount held), and later, in another database
transaction, `PENDING → PROCESSING → COMPLETED`, `→ REJECTED` or `→ FAILED`, depending
on the provider's answer (see [payments.md](payments.md)). Every step is stored in the
status history (`GET /api/v1/transactions/{id}/status-history`), oldest first, with who
caused it; a step applied by TPS itself in the background has no `changedBy`.

## Rules

First the rules of the type (only reversals have some, see [Reversals](#reversals)).
Then, in this order, for each customer account of the operation (the debited one
first), after it is locked:

| Rule | Error code (422) |
|---|---|
| The account exists | `404 ACCOUNT_NOT_FOUND` (nothing is recorded) |
| A suspended account receives and sends nothing | `ACCOUNT_SUSPENDED` |
| A closed account receives and sends nothing | `ACCOUNT_CLOSED` |
| The currency is the account's currency | `CURRENCY_MISMATCH` |
| A debited account has the available funds: its balance minus the money on hold for pending payments | `INSUFFICIENT_FUNDS` |

What each account status allows:

| Status | Debit (money out) | Credit (money in) |
|---|:-:|:-:|
| `ACTIVE` | ✔ | ✔ |
| `SUSPENDED` | ✘ | ✘ |
| `CLOSED` | ✘ | ✘ |

A rejection is recorded: the transaction is `REJECTED` with the code and an
explanation, and the response is `422` Problem Details with the same `code` plus the
`transactionId`:

```json
{
  "type": "about:blank",
  "title": "Unprocessable Content",
  "status": 422,
  "detail": "The account does not have enough funds for this operation.",
  "instance": "/api/v1/withdrawals",
  "code": "INSUFFICIENT_FUNDS",
  "transactionId": "0193b2d0-...",
  "requestId": "3f2a9c1e-...",
  "timestamp": "2026-11-25T15:04:12.345Z"
}
```

Request validation (`400 VALIDATION_FAILED`, nothing recorded): `amount` is a positive
decimal string with at most 2 decimals (`"1250.50"`), `currency` is `HNL` or `USD`,
`description` is optional (1 to 200 characters, not blank). A transfer's two accounts
must be different.

## Transfers

`POST /api/v1/transfers` moves money from `sourceAccountId` to `destinationAccountId`:
one journal entry debits one and credits the other, so neither side ever moves without
the other. Both accounts must be `ACTIVE` and in the transfer's currency, and the
source must have the funds; a transfer between two currencies is
`CURRENCY_MISMATCH` (there is no currency exchange). The settlement account is not
involved: the money TPS holds does not change.

A transfer appears in the history of both accounts
(`GET /api/v1/transactions?accountId=` matches either side).

## Reversals

A completed deposit, withdrawal or transfer is corrected by **reversing** it:
`POST /api/v1/transactions/{id}/reversals` with a `reason`. The reversal is a new
transaction (`REVERSAL`) with its own idempotency key and journal entry, moving the
same amount between the same accounts in the other direction. The original becomes
`REVERSED` in the same database transaction and keeps its journal entry: the ledger
and the statements show both movements, and nothing is changed or deleted.

| Original | Reversal's journal entry |
|---|---|
| `DEPOSIT` into A | debit A, credit `SETTLEMENT-<currency>` |
| `WITHDRAWAL` from A | debit `SETTLEMENT-<currency>`, credit A |
| `TRANSFER` A → B | debit B, credit A |

Rules of a reversal, checked before the account rules:

| Rule | Error code |
|---|---|
| The transaction exists | `404 TRANSACTION_NOT_FOUND` (nothing is recorded) |
| It was not reversed already | `422 TRANSACTION_ALREADY_REVERSED` |
| It is a completed deposit, withdrawal or transfer (not rejected, not a reversal, not a payment) | `422 TRANSACTION_NOT_REVERSIBLE` |

Then the account rules above apply to the reversal itself: the accounts must be
`ACTIVE` (reactivate a suspended account first), and the account debited now must have
the funds. A deposit whose money was already spent is refused with
`INSUFFICIENT_FUNDS` until the funds are back: a reversal never overdraws.

**At most one reversal completes per transaction.** The original is locked
(`FOR UPDATE`) while a reversal checks it, so two operators reversing the same
transaction at the same time are served one after the other: the second gets
`TRANSACTION_ALREADY_REVERSED`. The database also allows only one `COMPLETED` reversal
per original. Every attempt, completed or rejected, is listed by
`GET /api/v1/transactions/{id}/reversals`, oldest first, and the original's status
history shows who reversed it and when.

### Example: a transfer and its reversal

```bash
curl -i -X POST http://localhost:8080/api/v1/transfers \
  -H "Authorization: Bearer <token>" -H "Content-Type: application/json" \
  -H "Idempotency-Key: 5b2c0f4e-8a61-4d4e-9d0a-0c7a3f1b2e90" \
  -d '{"sourceAccountId": "<account A>", "destinationAccountId": "<account B>",
       "amount": "400.00", "currency": "HNL", "description": "Rent"}'
```

`201 Created`, with `"type": "TRANSFER"` and `"status": "COMPLETED"`. It went to the
wrong account, so it is reversed:

```bash
curl -i -X POST http://localhost:8080/api/v1/transactions/<transfer id>/reversals \
  -H "Authorization: Bearer <token>" -H "Content-Type: application/json" \
  -H "Idempotency-Key: 0e6b1d7a-3c55-4f0e-a3b9-2d8e6f4c1a77" \
  -d '{"reason": "Sent to the wrong account"}'
```

```json
{
  "id": "0193c4e1-...",
  "type": "REVERSAL",
  "status": "COMPLETED",
  "amount": "400.00",
  "currency": "HNL",
  "sourceAccountId": "<account B>",
  "destinationAccountId": "<account A>",
  "reversedTransactionId": "<transfer id>",
  "description": "Sent to the wrong account",
  "journalEntryId": "0193c4e1-...",
  "rejectionCode": null,
  "rejectionDetail": null,
  "createdBy": "0193a1b2-...",
  "createdAt": "2026-11-30T16:20:01.104Z",
  "updatedAt": "2026-11-30T16:20:01.109Z",
  "processedAt": "2026-11-30T16:20:01.109Z"
}
```

The transfer is now `REVERSED`. Reversing it again, with any key, is
`422 TRANSACTION_ALREADY_REVERSED`.

## Idempotency: safe retries

A client that sends a deposit and gets no answer (a timeout, a dropped connection)
cannot know whether the money moved. It must be able to **retry without moving it
twice**. Every request that moves money therefore carries an `Idempotency-Key` header:
a value the client generates once per operation (a UUID is recommended) and sends
again, unchanged, on every retry of that operation.

| Request | Response |
|---|---|
| New key | Processed: `201` (completed) or `422` (rejected) |
| Same key, same request | **The first result again**, same status code, plus `Idempotent-Replayed: true`. Nothing is processed. The body is the transaction as it is now: if it was reversed since, its status is `REVERSED` |
| Same key, different request | `422 IDEMPOTENCY_KEY_REUSED` |
| Same key, sent twice at the same time | The second waits for the first, then gets its result. The money moves once |
| No key, or a malformed one | `400` |

- Keys are **unique per user**: two operators may use the same value independently.
- Keys **never expire**: the stored result is the transaction itself, which is kept forever.
- "Same request" means the same type, accounts, amount (`10` and `10.00` are the same),
  currency and description (for a reversal: the same original and reason), compared
  through a SHA-256 fingerprint stored with the transaction.
- A retry of a *rejected* request gets the same rejection, even if the account has the
  funds now. To try again after fixing the cause, use a **new key**: it is a new
  operation.
- If a request fails unexpectedly (`409` lock timeout, `500`), nothing was recorded, and
  retrying with the same key is safe.

### Example: a deposit and its retry (as an operator)

```bash
curl -i -X POST http://localhost:8080/api/v1/deposits \
  -H "Authorization: Bearer <token>" -H "Content-Type: application/json" \
  -H "Idempotency-Key: 8e03978e-40d5-43e8-bc93-6894a57f9324" \
  -d '{"accountId": "<account id>", "amount": "1500.00", "currency": "HNL",
       "description": "Salary"}'
```

```http
HTTP/1.1 201 Created
Location: http://localhost:8080/api/v1/transactions/0193b2d0-...
```

```json
{
  "id": "0193b2d0-...",
  "type": "DEPOSIT",
  "status": "COMPLETED",
  "amount": "1500.00",
  "currency": "HNL",
  "sourceAccountId": null,
  "destinationAccountId": "<account id>",
  "description": "Salary",
  "journalEntryId": "0193b2d0-...",
  "rejectionCode": null,
  "rejectionDetail": null,
  "createdBy": "0193a1b2-...",
  "createdAt": "2026-11-25T15:04:12.345Z",
  "updatedAt": "2026-11-25T15:04:12.351Z",
  "processedAt": "2026-11-25T15:04:12.351Z"
}
```

Sending exactly the same request again returns the same `201` and body, with
`Idempotent-Replayed: true`, and the balance does not change.

## Concurrency

Every operation locks, **always in this order**:

1. its customer accounts, `SELECT ... FOR SHARE`, in ascending id order;
2. its own transaction row (inserted; its unique key makes a duplicate wait);
3. for a reversal, the original transaction, `SELECT ... FOR UPDATE`;
4. their ledger accounts (and the settlement account), `SELECT ... FOR UPDATE`, in
   ascending id order.

A payment's second step (applying the provider's answer) follows the same order: its
account (`FOR SHARE`), its transaction (`FOR UPDATE`), the ledger accounts, and only then
its payment record. Holds are placed while the ledger account is locked, and every
debit reads them after taking that lock, so held money cannot be spent twice.

| Situation | What happens |
|---|---|
| Many withdrawals on one account | Serialized on its ledger account: each sees the balance left by the previous one. The account is never overdrawn; the refused ones are `REJECTED INSUFFICIENT_FUNDS` |
| A suspension while withdrawals run | The suspension (`FOR UPDATE` on the account) waits for the withdrawals holding it; later withdrawals see `SUSPENDED`. None completes after the suspension |
| Deposits and withdrawals on the same accounts | Same lock order everywhere, so they wait for each other but never deadlock |
| Transfers `A → B` and `B → A` at the same time | Both lock A and B in ascending id order, whatever the direction: no deadlock |
| Many transfers out of one account | Serialized on its ledger account, like withdrawals: never overdrawn |
| Several reversals of one transaction | Serialized on the original: exactly one completes, the others are `REJECTED TRANSACTION_ALREADY_REVERSED` |
| A reversal of a deposit while its money is withdrawn | Serialized on the ledger account: the reversal completes only if the whole amount is still there |
| A pending payment and withdrawals of the same money | Serialized on the ledger account: the hold counts against the available balance, so only one of them gets the money |
| A lock held too long by someone else | After `tps.transactions.lock-timeout` (5 s) the operation gives up: `409 CONCURRENT_MODIFICATION`, nothing recorded, safe to retry |

`TransactionConcurrencyTests` and `PaymentConcurrencyTests` run each of these with
several threads against a real PostgreSQL database.

## Database guarantees (migrations `V6`, `V7` and `V8`)

| Rule | How |
|---|---|
| A deposit has only a destination, a withdrawal or a payment only a source, a transfer two different accounts, a reversal at least one | `CHECK` |
| Only a payment is ever `PENDING` or `FAILED`, and a payment is never `REVERSED` | `CHECK` |
| Every reversal, and only a reversal, points to its original (never itself) and gives its reason | `CHECK` |
| A reversal is never reversed | `CHECK` |
| At most one completed reversal per transaction | partial `UNIQUE` index |
| Amounts are positive | `CHECK` |
| A journal entry exactly when `COMPLETED` (or `REVERSED`) | `CHECK` |
| A rejection code exactly when `REJECTED` (or `FAILED`) | `CHECK` |
| One transaction per user and idempotency key | `UNIQUE (created_by, idempotency_key)` |
| What was requested (including the original of a reversal) never changes; a final status is final | trigger `tps_guard_transaction_update` |
| Transactions and their history are never deleted; history never changes | triggers |

## Endpoints

| Method and path | Permission | Description |
|---|---|---|
| `POST /api/v1/deposits` | `DEPOSIT_EXECUTE` | Deposit cash into an account (requires `Idempotency-Key`) |
| `POST /api/v1/withdrawals` | `WITHDRAWAL_EXECUTE` | Withdraw cash from an account (requires `Idempotency-Key`) |
| `POST /api/v1/transfers` | `TRANSFER_EXECUTE` | Transfer money between two accounts (requires `Idempotency-Key`) |
| `POST /api/v1/transactions/{transactionId}/reversals` | `REVERSAL_EXECUTE` | Reverse a completed deposit, withdrawal or transfer (requires `Idempotency-Key`) |
| `GET /api/v1/transactions?accountId=&type=&status=` | `TRANSACTION_READ` | Transactions, newest first; `accountId` matches either side |
| `GET /api/v1/transactions/{transactionId}` | `TRANSACTION_READ` | A transaction |
| `GET /api/v1/transactions/{transactionId}/status-history` | `TRANSACTION_READ` | Its statuses, oldest first |
| `GET /api/v1/transactions/{transactionId}/reversals` | `TRANSACTION_READ` | Its reversals, completed and rejected, oldest first |

Payments have their own endpoints (`/api/v1/payments`, see [payments.md](payments.md));
they also appear here, with `"type": "PAYMENT"`. Operators deposit, withdraw, transfer,
reverse, pay and read; auditors read; administrators have no access (see
[security.md](security.md)).

## Known limitations

- **No currency exchange, no partial reversals.** A payment cannot be reversed: once
  the provider paid, undoing it is a refund at the provider (planned after v1).
- **Any operator can reverse any transaction**, including their own. A four-eyes rule
  (a second person approves each reversal) is planned after v1; every reversal records
  who asked for it and why.
- **Reversals do not cascade.** Reversing a deposit whose money funded a transfer does
  not reverse the transfer: each transaction is reversed on its own.
- **Rejected requests are stored.** A client that keeps retrying with new keys
  against an empty account adds a row each time; rate limiting is not implemented yet.
- **Every deposit and withdrawal (and their reversals) locks the settlement account of
  its currency**, a serialization point acceptable at this project's volumes (see
  ADR 0006). Transfers do not.
