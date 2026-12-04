# Payments

How TPS pays beneficiaries outside itself, through a payment provider: holding the money
while the provider decides, surviving timeouts and provider errors without ever paying
twice or losing track of the money, and the simulated provider that makes every one of
those situations reproducible. The reasoning behind these choices is in
[ADR 0009](adr/0009-payments-and-provider-integration.md); the engine every payment goes
through is described in [transactions.md](transactions.md).

## In one picture

```
 POST /api/v1/payments   (Idempotency-Key)
        │
        ▼
 ① one database transaction (the transaction engine)
     lock the account, check the rules, HOLD the amount
     transaction PENDING + payment record (first attempt scheduled)       commit
        │                                   └─ a rule fails → REJECTED → 422
        ▼
 ② call the provider over HTTP            (no database transaction open)
     POST <provider>/payments  { reference = transaction id, ... }
        │
        ▼
 ③ one database transaction: record the attempt and apply the answer
     APPROVED        → post the journal entry, capture the hold → COMPLETED  201
     DECLINED        → release the hold → REJECTED  PAYMENT_DECLINED         422
     FAILED          → release the hold → FAILED    PAYMENT_PROVIDER_FAILED  502
     PENDING/UNKNOWN → nothing moves, schedule the next attempt → PENDING   202
                                                                    │
 PaymentWorker, every second  ◄─────────────────────────────────────┘
     takes the payments due (FOR UPDATE SKIP LOCKED), repeats ② and ③
     with the SAME reference, until a final answer or the retries run out
```

A **payment** is a `PAYMENT` transaction (the money: rules, hold, journal entry, status)
plus a payment record in the payments module (who is paid, through which provider, what
it answered, when to ask again). Both share the same id, which is also the payment's
reference at the provider.

### Sequence: a payment the provider decides later

The provider is called between two database transactions, never inside one: a slow
provider never keeps a lock, and a crash in between leaves the money on hold, never lost.
This is scenario `…9002` of the simulator (pending first, then approved).

```mermaid
sequenceDiagram
    autonumber
    actor Client as Client (operator)
    participant Pay as PaymentService
    participant Engine as transactions module
    participant DB as PostgreSQL
    participant Provider as Payment provider (simulator)
    participant Worker as PaymentWorker

    Client->>Pay: POST /api/v1/payments<br/>Idempotency-Key: k2, {from A, 150.00 HNL, beneficiary …9002}
    Pay->>Engine: submit PAYMENT (k2)
    Note over Engine,DB: database transaction ①
    Engine->>DB: lock A, check the rules, available balance (balance − holds)
    Engine->>DB: INSERT hold 150.00 ACTIVE, transaction PENDING, payment record
    DB-->>Engine: commit
    Pay->>Provider: POST /payments {reference = transaction id} (timeouts 1 s / 3 s)
    Provider-->>Pay: 202 PENDING
    Note over Pay,DB: database transaction ③
    Pay->>DB: record attempt 1, schedule attempt 2 (backoff + jitter)
    Pay-->>Client: 202 Accepted, PENDING, Location: /payments/{id}

    loop every second
        Worker->>DB: payments due: SELECT … FOR UPDATE SKIP LOCKED
    end
    Worker->>Provider: POST /payments {the SAME reference}
    Provider-->>Worker: 201 APPROVED
    Note over Worker,DB: database transaction ③ again
    Worker->>DB: lock A, its transaction, the ledger accounts, the payment
    Worker->>DB: journal entry (debit A, credit SETTLEMENT-HNL), hold CAPTURED
    Worker->>DB: transaction COMPLETED, attempt 2 recorded
    DB-->>Worker: commit

    Client->>Pay: GET /api/v1/payments/{id}
    Pay-->>Client: 200 COMPLETED, attempts: 2
```

If the provider never gives a final answer, the payment stays `PENDING` with its money on
hold after the last retry, and the daily reconciliation settles it from the provider's
statement ([reconciliation.md](reconciliation.md)).

## Lifecycle and responses

| Status | Meaning | Response to `POST` (and to any retry with the same key) |
|---|---|---|
| `PENDING` | The amount is on hold; the provider has not given a final answer yet | `202 Accepted`, `Location: /api/v1/payments/{id}` |
| `COMPLETED` | The provider paid; the journal entry moved the money | `201 Created` |
| `REJECTED` | A rule refused it before the provider was called, or the provider declined it | `422` Problem Details: `code` (`INSUFFICIENT_FUNDS`, `ACCOUNT_SUSPENDED`, ..., or `PAYMENT_DECLINED`), `transactionId`, `providerCode` if the provider gave one |
| `FAILED` | The provider will not process it (it refused the request itself) | `502` Problem Details: `PAYMENT_PROVIDER_FAILED`, `transactionId`, `providerCode` |

A pending payment is followed with `GET /api/v1/payments/{id}`: `status`, `attempts`,
`nextAttemptAt`, `providerReference` and, if it never got a final answer,
`retriesExhausted`. Every call to the provider is listed by
`GET /api/v1/payments/{id}/attempts`.

A payment **cannot be reversed** (`422 TRANSACTION_NOT_REVERSIBLE`): once the provider
paid, the money is outside TPS, and getting it back is a refund at the provider,
planned after v1.

## Holds: ledger balance and available balance

While a payment is `PENDING`, its amount is **held** in the source account:

| | Ledger balance | Available balance |
|---|---|---|
| Account with 100.00 | 100.00 | 100.00 |
| A payment of 40.00 is pending | 100.00 | **60.00** |
| The provider pays: the journal entry is posted, the hold captured | 60.00 | 60.00 |
| ... or declines: the hold is released | 100.00 | 100.00 |

Every debit (withdrawals, transfers, reversals, payments) is checked against the
**available** balance, so held money cannot be spent twice. `GET /api/v1/accounts/{id}/balance`
shows both. Holds are placed while the account's ledger account is locked, and every
debit reads them after taking the same lock, so a hold and a withdrawal racing for the
same money are applied one after the other.

The rules (account `ACTIVE`, currency, available funds) are checked **when the money is
held**, not when the provider answers: if the account is suspended while a payment is
pending, the payment still completes once the provider pays, because the money already
left. An account with money on hold cannot be closed (its balance is not zero).

## The provider's answers

The provider adapter (`HttpPaymentProvider`) turns whatever happens into one outcome,
never an exception. The rule behind it: **only an answer that proves the payment was not
made may release its money.**

| What happened | Outcome | Effect |
|---|---|---|
| `2xx` `APPROVED` | `APPROVED` | Completed |
| `2xx` `DECLINED` (e.g. beneficiary account closed) | `DECLINED` | Rejected, hold released |
| `2xx` `PENDING` | `PENDING` | Asked again later |
| `4xx` (the request itself is refused) | `FAILED` | Failed, hold released |
| `401`, `403` (our credentials) | `UNKNOWN` | Asked again later: fixing the key lets it go through |
| `408`, `409`, `425`, `429`, `5xx` | `UNKNOWN` | Asked again later |
| Timeout, connection error, unreadable answer | `UNKNOWN` | Asked again later: the provider **may have paid** |

Timeouts are explicit: 1 s to connect, 3 s to answer (`tps.payments.provider.*`).

## Retries

A payment without a final answer is asked again by the **worker**, a background task
that runs every second:

- **Same reference, every time.** The provider deduplicates by the reference (the
  payment's id), so asking again never pays twice: it answers what it did with it.
- **Exponential backoff with jitter.** The wait doubles after each attempt (1 s, 2 s,
  4 s, ... up to 5 min), and each wait is random between half of it and all of it, so
  payments that failed together are not retried together.
- **A limit.** After 8 attempts without a final answer the payment stays `PENDING`, its
  money stays on hold, and it is flagged `retriesExhausted`. It is **never** failed and
  released automatically: if the provider did pay, releasing the money would let it be
  spent twice. It is resolved by [reconciliation](reconciliation.md): if the
  provider's statement shows it paid, it completes; if the complete statement does not
  list it, an operator can release its money.
- **Safe with several workers or instances.** The worker takes the payments due with
  `FOR UPDATE SKIP LOCKED` and leases them for 30 s (`attempt-lease`): no two workers
  take the same payment, and if one stops mid-way, another takes it when the lease
  ends.
- **Crash-safe.** The first attempt is scheduled in the same database transaction that
  records the payment: if the application stops before calling the provider, the
  worker calls it when the lease ends.
- **Applied once.** Applying an answer locks the transaction and does nothing if it is
  no longer `PENDING`: the same answer applied twice (a request and the worker, two
  workers) moves the money once.

## Idempotency, twice

| Between | Key | Guarantees |
|---|---|---|
| The client and TPS | `Idempotency-Key` header, unique per user | A retried `POST` returns the same payment in its current state and calls nothing; another beneficiary or amount with the same key is `422 IDEMPOTENCY_KEY_REUSED` |
| TPS and the provider | The payment's id, sent as `reference` | A retried call is the same payment at the provider: never paid twice |

The beneficiary is part of the request's fingerprint: the same key with a different
beneficiary is a different request, refused.

## The simulated provider

TPS ships with a provider that does not exist: the **simulator** module, at
`POST /simulator/v1/payments` (outside `/api`, not in the OpenAPI document). TPS calls it
over HTTP exactly as it would call a real provider. It has its own API key
(`X-Api-Key`), its own records (deduplicated by reference), and a behaviour chosen by the
**last four digits of the beneficiary's account number**:

| Beneficiary account ends in | The simulator | What TPS does |
|---|---|---|
| anything else | Approves at once | `201 COMPLETED` |
| `9001` | Declines: `BENEFICIARY_ACCOUNT_CLOSED` | `422 PAYMENT_DECLINED`, hold released |
| `9002` | Answers `PENDING`, approves when asked again | `202`, then `COMPLETED` on the next attempt |
| `9003` | Approves at once, but answers after 5 s | Timeout: `202`, money held; the next attempt finds it approved, paid once |
| `9004` | `503` twice, then approves | `202`, two `UNKNOWN` attempts, then `COMPLETED` |
| `9005` | Refuses the request: `422 UNSUPPORTED_BENEFICIARY_BANK` | `502 PAYMENT_PROVIDER_FAILED`, hold released |
| `9006` | `503` always | `202`, retried 8 times, then `retriesExhausted`, money still held |
| `9007` | Approves, but every answer is lost: `504` | `202`, retried until exhausted; reconciliation completes it |
| `9008`, `9009`, `9010` | Approve at once; the daily statement then disagrees | `201`; see [reconciliation.md](reconciliation.md#the-providers-statement) |

Its answer: `200 {paymentId, reference, status, reasonCode, message}`; `422`, `503` or
`504` `{code, message}`; `409` if a reference is reused for a different payment; `401`
without the right key. It also publishes a daily statement of the payments it received,
which [reconciliation](reconciliation.md) compares with TPS's records.

### Example: a payment whose answer arrives too late (as an operator)

```bash
curl -i -X POST http://localhost:8080/api/v1/payments \
  -H "Authorization: Bearer <token>" -H "Content-Type: application/json" \
  -H "Idempotency-Key: 7c1d2e3f-4a5b-4c6d-8e9f-0a1b2c3d4e5f" \
  -d '{"sourceAccountId": "<account id>", "amount": "400.00", "currency": "HNL",
       "beneficiary": {"name": "Water Company", "accountNumber": "HN00BANK00009003"},
       "description": "Invoice 2026-11"}'
```

```http
HTTP/1.1 202 Accepted
Location: http://localhost:8080/api/v1/payments/0193d5f2-...
```

```json
{
  "id": "0193d5f2-...",
  "status": "PENDING",
  "amount": "400.00",
  "currency": "HNL",
  "sourceAccountId": "<account id>",
  "beneficiary": {"name": "Water Company", "accountNumber": "HN00BANK00009003"},
  "description": "Invoice 2026-11",
  "provider": "SIMULATOR",
  "providerReference": null,
  "providerCode": null,
  "attempts": 1,
  "nextAttemptAt": "2026-11-30T16:40:03.512Z",
  "retriesExhausted": false,
  "journalEntryId": null,
  "rejectionCode": null,
  "rejectionDetail": null,
  "createdBy": "0193a1b2-...",
  "createdAt": "2026-11-30T16:40:00.102Z",
  "updatedAt": "2026-11-30T16:40:03.011Z",
  "processedAt": null
}
```

The provider did not answer within 3 s, so TPS does not know whether it paid: the 400.00
stay on hold (available balance reduced, ledger balance unchanged). A second later the
worker asks again with the same reference; the provider answers that it is approved,
and `GET /api/v1/payments/0193d5f2-...` shows `"status": "COMPLETED"`, two attempts
(`UNKNOWN` with code `TIMEOUT`, then `APPROVED`) and one journal entry.

## Database guarantees (migrations `V8` and `V9`)

| Rule | How |
|---|---|
| A hold is positive, and ends once: `ACTIVE → CAPTURED` or `RELEASED`; nothing else changes | `CHECK`, trigger `tps_guard_account_hold_update` |
| One hold per operation | `UNIQUE (transaction_id)` |
| A payment only debits its source account | `CHECK` on `transactions` |
| Only a payment is `PENDING` or `FAILED`; a payment is never `REVERSED` | `CHECK` on `transactions` |
| One payment record per payment transaction | primary key = foreign key to `transactions` |
| The provider's id of a payment belongs to one payment | `UNIQUE (provider, provider_reference)` |
| Who is paid and through which provider never changes; attempts never decrease | trigger `tps_guard_payment_update` |
| A payment whose retries ran out is not scheduled | `CHECK` |
| Every call to the provider is kept as it happened | triggers: `payment_attempts` is append-only |
| Holds, payments and attempts are never deleted | triggers |

## Configuration

| Property | Default | Meaning |
|---|---|---|
| `tps.payments.provider.base-url` | the simulator of this application | The provider's API |
| `tps.payments.provider.api-key` | none: **required** (`TPS_PAYMENTS_PROVIDER_API_KEY`) | The key TPS presents |
| `tps.payments.provider.connect-timeout` / `read-timeout` | `1s` / `3s` | After these, the outcome is unknown |
| `tps.payments.retry.initial-delay` / `max-delay` / `max-attempts` | `1s` / `5m` / `8` | Backoff and limit |
| `tps.payments.attempt-lease` | `30s` | How long a claimed payment is reserved |
| `tps.payments.worker.enabled` / `interval` / `batch-size` | `true` / `1s` / `20` | The background worker |
| `tps.simulator.api-key` | none: **required** (`TPS_SIMULATOR_API_KEY`) | The key the simulator expects (the same value) |
| `tps.simulator.late-answer` | `5s` | How late scenario `9003` answers |

The local (`dev`) profile and `docker-compose.yml` use the throwaway key
`local-simulator-key`; a real deployment sets its own.

## Endpoints

| Method and path | Permission | Description |
|---|---|---|
| `POST /api/v1/payments` | `PAYMENT_EXECUTE` | Pay a beneficiary outside TPS (requires `Idempotency-Key`) |
| `GET /api/v1/payments?accountId=&status=` | `TRANSACTION_READ` | Payments, newest first |
| `GET /api/v1/payments/{paymentId}` | `TRANSACTION_READ` | A payment, with what the provider answered |
| `GET /api/v1/payments/{paymentId}/attempts` | `TRANSACTION_READ` | Every call to the provider, in order |

Operators pay and read; auditors read; administrators have no access (see
[security.md](security.md)). Payments also appear in `GET /api/v1/transactions` with
`"type": "PAYMENT"`.

## Known limitations

- **One provider**, the simulator. The port (`PaymentProvider`) is ready for others; a
  second one needs only an adapter.
- **Polling, no webhooks.** TPS asks the provider again instead of being notified;
  webhooks (with signed requests) are a possible improvement.
- **Exhausted payments wait for reconciliation.** A payment whose retries ran out is
  settled by the provider's statement, or released by an operator once a complete
  statement proves the provider never had it ([reconciliation.md](reconciliation.md)).
- **No refunds, no fees, no incoming payments.** Planned after v1.
- **The simulator is always on**, so the demo works out of the box; a deployment with a
  real provider would turn it off.
