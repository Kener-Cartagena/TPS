# ADR 0010 — Reconciliation with the provider's statements

- **Status:** Accepted
- **Date:** 2026-12-01

## Context

Phase 6 (ADR 0009) left two kinds of payments TPS cannot settle on its own:

- a payment the provider processed but whose answer never arrived, so it is still
  `PENDING` with its money on hold, possibly with its retries exhausted;
- a payment the provider never received, whose money stays on hold forever, because
  TPS never releases money that may have been paid.

Beyond them, TPS's records can disagree with the provider's for reasons no call reveals:
a different amount settled, a payment listed twice, a payment returned by the
beneficiary's bank after it was paid, a payment made at the provider without TPS. A
financial system must find these differences, report them, and keep the history of how
each was resolved. Real providers publish a daily statement (settlement report) of what
they did; reconciling it with the internal records is a daily job in every payment
operation.

## Decision

1. **The provider publishes a daily statement; TPS reads it through a port.** The
   simulator exposes `GET /simulator/v1/statements/{date}` (its API key): every payment
   it received that day (UTC) and processed, with its status (`PENDING`, `APPROVED`,
   `DECLINED`, `FAILED`, `RETURNED`), amount and reason, and whether the day is over
   (`complete`). A new module, `reconciliation`, reads it through a port,
   `ProviderStatements`, with an HTTP adapter (timeouts 1 s connect, 10 s read) that
   validates every line before anything is trusted: an answer that is not a valid
   statement of the day asked for fails the run (`502 PROVIDER_STATEMENT_UNAVAILABLE`).
   Rejected alternative: uploading a file (CSV) through the API, which adds parsing and
   storage without teaching anything new; another adapter of the same port can read
   files later.
2. **New simulator scenarios** make every discrepancy reproducible, chosen like the
   others by the last digits of the beneficiary account: `9007` approves but every
   answer is lost (`504`), `9008` settles 1.00 more than sent, `9009` is listed twice,
   `9010` is returned afterwards. A payment sent to the simulator directly (not through
   TPS) is one TPS does not know; `9006` (never processed) is one the provider does not.
3. **Matching rules** (`ReconciliationMatcher`, pure logic). The key is the payment's
   reference (its id). TPS's side is the payments of the provider created that day and
   sent to it (at least one call, or the first one scheduled); statement lines are
   matched by reference whatever their day, so a payment near midnight is not a false
   discrepancy. For each reference, in order: listed more than once is
   `DUPLICATE_AT_PROVIDER`; unknown to TPS is `MISSING_IN_TPS`; another amount or
   currency is `AMOUNT_MISMATCH`; `APPROVED`/`DECLINED`/`FAILED` against
   `COMPLETED`/`REJECTED`/`FAILED` is `MATCHED`; a final status for a payment TPS has
   `PENDING` is `SETTLED_FROM_STATEMENT`; pending on both sides is
   `PENDING_AT_PROVIDER`; anything else is `STATUS_MISMATCH`. A payment TPS sent and
   the statement does not list is `MISSING_AT_PROVIDER`.
4. **Only the provider's word moves money, still.** The statement is the provider's
   word, through another channel than the answer to a call. So a run **settles** a
   pending payment the statement shows final, exactly as an answer would: through the
   payments module's new public API, `PaymentReconciliation.applyStatement`, which
   locks in the global order and does nothing if the payment was settled meanwhile.
   Everything else is reported, never corrected automatically: an amount mismatch, a
   duplicate or a returned payment needs a person, and corrections such as refunds come
   after v1.
5. **Review and resolution.** Every discrepancy is `OPEN` until a person resolves it
   (`POST /reconciliation/items/{id}/resolution`, `RECONCILIATION_RUN`, a required
   note): `ACKNOWLEDGE` (handled outside TPS; no money moves) for any discrepancy, or
   `RELEASE_PAYMENT` only for a `MISSING_AT_PROVIDER` payment still `PENDING` whose
   retries ran out, found by a run whose statement was **complete** (the day was over,
   so its absence proves the provider never had it). Releasing fails the payment
   (`PAYMENT_NOT_PROCESSED`) and releases its hold. Evidence from the provider plus a
   person who confirms it: the strongest rule that still lets money held by mistake be
   freed. Rejected alternative: releasing it automatically, which a statement read too
   early, or a provider's bug, would turn into money paid twice. Four-eyes approval
   (a second person confirms) is planned after v1.
6. **Runs are history.** A run (`reconciliation_runs`) keeps the statement exactly as
   read (`reconciliation_statement_lines`) and one result per reference
   (`reconciliation_items`). One run at a time per provider and day (a partial unique
   index, `409 RECONCILIATION_IN_PROGRESS`); a run still `RUNNING` after
   `run-timeout` (10 min) was abandoned and is failed by the next one. A day can be
   reconciled again (e.g. today first, tomorrow once complete): the newer run
   supersedes the older in the reports, and a discrepancy a person acknowledged keeps
   its resolution (`resolutionCarriedFrom`) instead of being asked again.
7. **No database transaction around the provider.** A run starts (short transaction),
   reads the statement (no transaction), compares, settles each pending payment (its
   own transaction each), then records the statement, results and counts (one
   transaction). If the statement cannot be read, the run is `FAILED` with the reason.
8. **When.** On demand (`POST /reconciliation/runs {date}`, synchronous, `201`), and
   every day at 00:30 UTC for the day before (`tps.reconciliation.schedule.cron`).
   Today can be reconciled: its statement is incomplete, which is enough to settle
   pending payments but not to prove one missing. A day to come is
   `422 RECONCILIATION_DATE_INVALID`.
9. **API and permissions.** `RECONCILIATION_RUN` (operators) runs and resolves;
   `RECONCILIATION_READ` (operators and auditors) reads runs, their results, the
   statement they read, and the discrepancies report
   (`GET /reconciliation/discrepancies`, the open or resolved discrepancies of the
   latest run of every day). Administrators have no access.
10. **The database guards it** (migration `V11`): a run ends once and is superseded at
    most once; who ran which day never changes; statement lines are immutable; a
    result never changes, and only its review goes `OPEN → RESOLVED`, once; only a
    payment missing at the provider can have its money released; nothing is deleted.

## Consequences

- Positive: a payment whose answer was lost no longer waits forever; every difference
  between TPS and the provider is found, reported and resolved by a named person with a
  reason, and the evidence (the statement as read) is kept. The matching rules are pure
  and unit-tested; every outcome happens end to end in the tests, through the real
  simulator over HTTP. Another provider, or a file-based statement, needs only an
  adapter.
- Negative: reconciliation trusts that the statement is complete once the day is over;
  a provider that publishes late corrections needs reconciling the day again (which is
  supported). Matching is by reference only: a provider that changes references cannot
  be reconciled. Runs read whole days, fine for this project's volumes; a production
  system would stream large statements. Resolutions do not move money except releasing
  a payment the provider never had; refunds and adjustments come after v1.
