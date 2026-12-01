# ADR 0009 — Payments and provider integration

- **Status:** Accepted
- **Date:** 2026-11-30

## Context

Phases 4 and 5 built a transaction engine (ADR 0007, ADR 0008) in which every operation
is decided and executed inside TPS, in one database transaction. Phase 6 adds
**payments**: money that leaves TPS to a beneficiary at another institution, through a
payment provider. For the first time the outcome depends on a system TPS does not
control, which can:

- take seconds to answer, or never answer;
- fail temporarily, or refuse a request for good;
- process a payment and still fail to deliver its answer (a timeout after the fact).

Whatever happens, a payment must never be made twice, its money must never be spent
twice while the provider decides, and money that may have been paid must never be
released. And it must all be reproducible without a real provider.

## Decision

1. **Scope.** Outgoing payments from a customer account to an external beneficiary,
   through one provider. Out of scope: incoming payments (provider feeds, Phase 7),
   fees, webhooks, and refunds. A `PAYMENT` cannot be reversed
   (`TRANSACTION_NOT_REVERSIBLE`): once paid, the money is outside TPS, and getting it
   back is a refund at the provider, planned after v1. This replaces what ADR 0008 said
   about refunds belonging to Phase 6.
2. **Two new modules.** `payments` owns everything about the provider: the beneficiary,
   the provider port (`PaymentProvider`) and its HTTP adapter, the attempts, the retries
   and the API. `simulator` is the provider itself, with no dependency on any module.
   `transactions` stays unaware of providers: it exposes a public API,
   `PaymentTransactions`, to submit a payment and later complete, decline or fail it.
   Dependencies: `payments → transactions → accounts → ledger`. `IdempotencyKey` and
   `TransactionStatus` move to the `transactions` API package, since payments uses them.
3. **The provider is never called inside a database transaction.** A payment takes three
   steps: (1) one database transaction checks the rules, holds the amount and records
   the payment `PENDING`, with its first attempt already scheduled; (2) the provider is
   called; (3) one database transaction records the answer and applies it to the money.
   A slow provider never holds a lock or a connection, and if the application stops
   between (1) and (2), the worker calls the provider when the lease ends.
4. **The lifecycle of ADR 0007, unchanged.** `CREATED → PENDING` (amount held),
   `PENDING → PROCESSING → COMPLETED` (paid), `PENDING → REJECTED` (declined),
   `PENDING → FAILED` (refused for good), and `CREATED → REJECTED` (a rule failed, the
   provider is never called). `TransactionType` declares that a payment settles later;
   the engine branches on that property, not on the type.
5. **Holds, owned by accounts.** A pending payment holds its amount in an
   `account_holds` row (`ACTIVE → CAPTURED | RELEASED`). The available balance is the
   ledger balance minus active holds; every debit checks it. Holds are placed while the
   ledger account is locked, and read after taking that lock, so two operations cannot
   spend the same money. Rejected alternative: moving the money to an "in transit"
   ledger account at once, which adds two journal entries to every declined payment
   and blurs the ledger.
6. **Rules are checked when the money is held, not when the provider answers.**
   Completing a payment posts debit the customer account, credit the settlement account
   (the money leaves TPS's bank), and captures the hold, even if the account was
   suspended meanwhile: the provider already paid, and the hold guarantees the funds.
7. **An unknown outcome never releases the money.** Only an answer that proves the
   payment was not made (a decline, a refused request) releases it. Timeouts,
   connection errors, `5xx`, `408`, `409`, `425`, `429` and refused credentials are
   `UNKNOWN`: the payment stays `PENDING` and the same request is sent again, **with
   the same reference**, which the provider deduplicates, so it never pays twice.
   Retries are stored in the database (`next_attempt_at`, `attempts`), not kept in
   memory, so they survive a restart; they back off exponentially with jitter (1 s
   doubling up to 5 min, each wait random between half and all of it) and stop after 8
   attempts. Then the payment stays `PENDING` with its money on hold and is flagged
   `retriesExhausted`, for reconciliation (Phase 7). Rejected alternative: failing it
   after the last attempt, which would release money the provider may have paid.
8. **A worker, safe in parallel.** A scheduled task takes the payments due with
   `FOR UPDATE SKIP LOCKED` and leases them (`attempt-lease`, 30 s), so several workers
   or instances never take the same one, and a payment claimed by a worker that stops is
   taken again when the lease ends. The request that creates a payment makes its first
   attempt itself, covered by the same lease. Applying an answer locks the transaction
   and does nothing if it is no longer `PENDING`: an answer applied twice moves money
   once. Lock order, the global one: account (`FOR SHARE`), transaction
   (`FOR UPDATE`), ledger accounts, then the payment record.
9. **A simulated provider over real HTTP.** The simulator lives in the same application,
   at `/simulator/v1` (outside `/api` and the OpenAPI document), with its own table and
   its own API key, checked by its own security filter chain. The adapter calls it with
   `RestClient`, explicit timeouts (1 s connect, 3 s read) and the key, exactly as it
   would call a real provider. Its behaviour is chosen by the last four digits of the
   beneficiary account (approve, decline, pending, late answer, unavailable twice,
   refuse, always unavailable), so every situation is reproducible in tests and demos.
   Rejected alternatives: an in-memory fake (no real timeouts or serialization) and a
   separate container (more infrastructure for the same learning).
10. **API.** `POST /api/v1/payments` (`PAYMENT_EXECUTE`, `Idempotency-Key`) answers
    `201` (completed), `202` with `Location` (pending), `422` (a rule, or
    `PAYMENT_DECLINED` with the provider's `providerCode`) or `502`
    (`PAYMENT_PROVIDER_FAILED`), with the `transactionId`. A retry with the same key
    returns the payment in its current state and calls nothing. `GET /api/v1/payments`,
    `/{id}` and `/{id}/attempts` use `TRANSACTION_READ`. The beneficiary is part of the
    request's fingerprint. `502` comes from a new error category,
    `ExternalServiceException`, in `shared.error`.
11. **The database guards the same rules** (migrations `V8` and `V9`): holds end once
    and never change otherwise; only a payment is `PENDING` or `FAILED`, and it is never
    `REVERSED`; who is paid never changes; attempts are append-only; nothing is deleted.

## Consequences

- Positive: a provider that is slow, down, or answers too late can never make TPS pay
  twice, lose a payment, or let held money be spent: every case is a test, against a
  real database and a real HTTP call. The money and the provider are separate concerns
  in separate modules; another provider needs only a new adapter. Every call to the
  provider is traceable, which Phase 7 reconciliation builds on.
- Negative: a payment is no longer one database transaction, so its state is spread
  over two modules and three steps, and a payment can stay `PENDING` for minutes, or
  indefinitely if the provider never answers. Holding money that may not be paid is the
  price of never releasing money that may have been. Polling the provider is simpler
  than webhooks but adds load and latency. The simulator ships inside the application
  for convenience; a deployment with a real provider would turn it off.
