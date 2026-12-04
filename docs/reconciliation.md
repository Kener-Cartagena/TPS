# Reconciliation

How TPS checks its payments against the payment provider's own records: once a day (and
whenever an operator asks), it reads the provider's statement, compares it with what it
sent, settles the payments it never got an answer for, and reports every difference for a
person to resolve. The reasoning behind these choices is in
[ADR 0010](adr/0010-reconciliation-with-provider-statements.md); how payments work is in
[payments.md](payments.md).

## In one picture

```
 POST /api/v1/reconciliation/runs  {"date": "2026-11-30"}        (or every day at 00:30 UTC)
        │
        ▼
 ① start the run (one at a time per provider and day)             RUNNING
        │
        ▼
 ② read the provider's statement of that day        GET <provider>/statements/2026-11-30
        │                                          └─ cannot be read → FAILED → 502
        ▼
 ③ compare, reference by reference: TPS's payments of that day ↔ the statement's lines
        │
        ▼
 ④ a payment TPS still has PENDING and the statement shows final → settle it
        (APPROVED → COMPLETED, DECLINED → REJECTED, FAILED → FAILED), as if the
        provider had answered: the money moves, or its hold is released
        │
        ▼
 ⑤ record the statement as read, one result per reference, the counts    COMPLETED  201
        every discrepancy stays OPEN until a person resolves it
```

### Sequence: a payment whose answer was lost

Scenario `…9007` of the simulator: the provider pays, but every answer to TPS is lost, so
TPS keeps the money on hold. The provider's statement of the day is what settles it.

```mermaid
sequenceDiagram
    autonumber
    actor Operator
    participant Rec as ReconciliationService
    participant DB as PostgreSQL
    participant Provider as Payment provider (simulator)
    participant Payments as payments module

    Operator->>Rec: POST /api/v1/reconciliation/runs {"date": "2026-12-04"}
    Rec->>DB: INSERT run RUNNING (one per provider and day)
    Rec->>Provider: GET /statements/2026-12-04 (X-Api-Key)
    Provider-->>Rec: lines: reference, amount, status APPROVED, …
    Rec->>Payments: TPS's payments of that day
    Payments-->>Rec: the payment, PENDING (retries exhausted or not)
    Rec->>Rec: compare reference by reference
    Note over Rec: PENDING in TPS, APPROVED in the statement → SETTLED_FROM_STATEMENT
    Rec->>Payments: apply APPROVED, as if the provider had answered
    Payments->>DB: journal entry, hold CAPTURED, transaction COMPLETED
    Rec->>DB: statement lines, one item per reference, counts, run COMPLETED
    Note over Rec,DB: other differences (missing, duplicated, another amount or status) stay OPEN for a person
    Rec-->>Operator: 201 Created, the run with its counts
```

## Results

Each payment reference gets exactly one result (`outcome`), and a `reviewStatus`:
`NOT_REQUIRED`, or `OPEN` for a discrepancy a person must look into.

| Outcome | What TPS has | What the statement says | Review |
|---|---|---|---|
| `MATCHED` | `COMPLETED` / `REJECTED` / `FAILED` | `APPROVED` / `DECLINED` / `FAILED`, same amount | — |
| `SETTLED_FROM_STATEMENT` | `PENDING` (no final answer to its calls) | a final status: the run applied it | — |
| `PENDING_AT_PROVIDER` | `PENDING` | `PENDING` | — |
| `MISSING_AT_PROVIDER` | a payment it sent that day | nothing | `OPEN` if TPS completed it, or gave up asking (retries exhausted); else — |
| `MISSING_IN_TPS` | nothing | a payment: made at the provider without TPS | `OPEN` |
| `AMOUNT_MISMATCH` | one amount or currency | another | `OPEN` |
| `STATUS_MISMATCH` | a final status | a contradicting one (e.g. `RETURNED` after TPS completed it) | `OPEN` |
| `DUPLICATE_AT_PROVIDER` | a payment | listed more than once | `OPEN` |

The order of the checks: duplicate, unknown to TPS, amount, status. Lines are matched by
reference whatever their day, so a payment sent just before midnight is not a false
discrepancy.

## Resolving a discrepancy (as an operator)

`POST /api/v1/reconciliation/items/{itemId}/resolution` with an `action` and a `note`
(required, kept with the item and in the audit trail):

| Action | For | Effect |
|---|---|---|
| `ACKNOWLEDGE` | any `OPEN` discrepancy | Looked into and handled outside TPS (e.g. a claim to the provider). No money moves. |
| `RELEASE_PAYMENT` | `MISSING_AT_PROVIDER` of a payment still `PENDING` whose retries ran out, found by a run whose statement was **complete** | The provider never had it: the payment `FAILED` (`PAYMENT_NOT_PROCESSED`) and its money is released. |

A statement is **complete** once its day is over. Today's statement is not: it can settle
pending payments, but not prove that one is missing, so releasing needs reconciling the
day again tomorrow (`422 RESOLUTION_NOT_ALLOWED` otherwise). Releasing a payment that is
not pending, or still being retried, is `422 PAYMENT_NOT_RELEASABLE`.

### Example: release a payment the provider never received

```bash
# The day after: reconcile yesterday, now that its statement is complete.
curl -X POST http://localhost:8080/api/v1/reconciliation/runs \
  -H "Authorization: Bearer <token>" -H "Content-Type: application/json" \
  -d '{"date": "2026-11-30"}'

# Its open discrepancies.
curl "http://localhost:8080/api/v1/reconciliation/runs/<run id>/items?reviewStatus=OPEN" \
  -H "Authorization: Bearer <token>"
```

```json
{
  "id": "0193e0a1-...",
  "runId": "0193e0a0-...",
  "businessDate": "2026-11-30",
  "reference": "0193d5f2-...",
  "paymentId": "0193d5f2-...",
  "outcome": "MISSING_AT_PROVIDER",
  "reviewStatus": "OPEN",
  "tpsStatus": "PENDING",
  "tpsAmount": "80.00",
  "tpsCurrency": "HNL",
  "providerPaymentId": null,
  "providerStatus": null,
  "statementLines": 0,
  "detail": "Pending in TPS, retries exhausted, and not in the statement: if the statement is complete, the provider never had it and its money can be released."
}
```

```bash
curl -X POST http://localhost:8080/api/v1/reconciliation/items/0193e0a1-.../resolution \
  -H "Authorization: Bearer <token>" -H "Content-Type: application/json" \
  -d '{"action": "RELEASE_PAYMENT", "note": "Not in the complete statement; confirmed with the provider, ticket 77."}'
```

The item is `RESOLVED` (`PAYMENT_RELEASED`, with the note, who and when), the payment
`FAILED` with `rejectionCode` `PAYMENT_NOT_PROCESSED`, and the 80.00 are available again.

## Reconciling a day again

Safe, and useful: today first (to settle what is pending), the next day again (with the
complete statement). Payments settled by the first run now match. The newer run
**supersedes** the older one (`supersededBy`): reports use only the latest run of each
day, and the items of a superseded run cannot be resolved (`409
RECONCILIATION_RUN_SUPERSEDED`). A discrepancy a person acknowledged keeps its resolution
in the new run (`resolutionCarriedFrom`) instead of being asked again.

One run at a time per provider and day (`409 RECONCILIATION_IN_PROGRESS`); a run still
running after `run-timeout` was abandoned (its process stopped) and is failed by the next
one.

## The provider's statement

The simulated provider publishes it at `GET /simulator/v1/statements/{date}` (with its
`X-Api-Key`), and TPS reads it over HTTP like any provider's:

```json
{
  "provider": "SIMULATOR",
  "date": "2026-11-30",
  "complete": true,
  "generatedAt": "2026-12-01T00:30:00.412Z",
  "lines": [
    {"paymentId": "4f1c...", "reference": "0193d5f2-...", "amount": 400.00, "currency": "HNL",
     "status": "APPROVED", "reasonCode": null, "receivedAt": "2026-11-30T16:40:00.130Z"}
  ]
}
```

It lists every payment the provider received that day (UTC) and processed. A payment it
never processed (every call failed) is not there. Every line is checked before anything
is trusted: an answer that is not a valid statement of the day asked for fails the run
with `502 PROVIDER_STATEMENT_UNAVAILABLE` (and its `runId`). Each run keeps the
statement exactly as read: `GET /api/v1/reconciliation/runs/{runId}/statement`.

The simulator scenarios that only show in the statement, by the last digits of the
beneficiary account (see [payments.md](payments.md) for the others):

| Account ends in | The provider | Reconciliation finds |
|---|---|---|
| `9006` | never processes it (`503` always) | `MISSING_AT_PROVIDER`: releasable once the statement is complete |
| `9007` | pays it, but every answer is lost (`504`) | `SETTLED_FROM_STATEMENT`: the payment completes |
| `9008` | pays it, and reports 1.00 more | `AMOUNT_MISMATCH` |
| `9009` | pays it, and lists it twice | `DUPLICATE_AT_PROVIDER` |
| `9010` | pays it, then the beneficiary's bank returns it | `STATUS_MISMATCH` (`RETURNED`) |
| — | a payment sent to the simulator directly, without TPS | `MISSING_IN_TPS` |

## Database guarantees (migration `V11`)

| Rule | How |
|---|---|
| One run at a time per provider and day | partial `UNIQUE` index on `RUNNING` runs |
| A run ends once; a finished run is only superseded, once; who ran which day never changes | trigger `tps_guard_reconciliation_run_update` |
| The statement is kept as it was read | triggers: `reconciliation_statement_lines` is immutable |
| One result per reference and run; the result never changes; only `OPEN → RESOLVED`, once | `UNIQUE (run_id, reference)`, trigger `tps_guard_reconciliation_item_update` |
| A resolution has its note, author and time | `CHECK` |
| Only a payment missing at the provider can have its money released | `CHECK` |
| Runs, lines and results are never deleted | triggers |

## Configuration

| Property | Default | Meaning |
|---|---|---|
| `tps.reconciliation.provider.base-url` | the simulator of this application | The provider's statement API |
| `tps.reconciliation.provider.api-key` | `tps.payments.provider.api-key` | The key TPS presents |
| `tps.reconciliation.provider.connect-timeout` / `read-timeout` | `1s` / `10s` | Then the run fails (`502`) |
| `tps.reconciliation.schedule.enabled` / `cron` | `true` / `0 30 0 * * *` | The daily run of the day before, in UTC |
| `tps.reconciliation.run-timeout` | `10m` | After this, a run still `RUNNING` was abandoned |

## Endpoints

| Method and path | Permission | Description |
|---|---|---|
| `POST /api/v1/reconciliation/runs` | `RECONCILIATION_RUN` | Reconcile a day (`{"date": "YYYY-MM-DD"}`) |
| `GET /api/v1/reconciliation/runs?date=&status=` | `RECONCILIATION_READ` | Runs, newest first |
| `GET /api/v1/reconciliation/runs/{runId}` | `RECONCILIATION_READ` | A run: counts, open discrepancies, superseded by |
| `GET /api/v1/reconciliation/runs/{runId}/items?outcome=&reviewStatus=` | `RECONCILIATION_READ` | Its results |
| `GET /api/v1/reconciliation/runs/{runId}/statement` | `RECONCILIATION_READ` | The statement it read |
| `GET /api/v1/reconciliation/discrepancies?reviewStatus=OPEN` | `RECONCILIATION_READ` | The unmatched report: discrepancies of the latest run of every day (`OPEN` or `RESOLVED`) |
| `GET /api/v1/reconciliation/items/{itemId}` | `RECONCILIATION_READ` | One result |
| `POST /api/v1/reconciliation/items/{itemId}/resolution` | `RECONCILIATION_RUN` | Resolve a discrepancy |

Operators reconcile and resolve; auditors read; administrators have no access (see
[security.md](security.md)). Runs and resolutions are also in the audit trail.

## Operational logs

Lines written during a run carry `reconciliationRunId`. Events to alert on have a stable
`event` field in the JSON logs of the `prod` profile: `reconciliation.run_completed`,
`reconciliation.discrepancy_found` (one per open discrepancy, with its `outcome` and
`reference`), `reconciliation.run_failed`, `payment.settled_from_statement`,
`payment.released_unprocessed`.

## Known limitations

- **One provider and its HTTP statement.** The port (`ProviderStatements`) is ready for
  another adapter, e.g. files dropped by the provider.
- **Matching by reference only.** A provider that does not echo TPS's reference cannot be
  reconciled.
- **Corrections are outside TPS.** Acknowledging a discrepancy moves no money; refunds and
  adjustments come after v1. Releasing a payment needs one person; four-eyes approval
  comes after v1.
- **Whole days.** A run reads the whole statement of a day, fine for this project's
  volumes.
