# Limitations and roadmap

What TPS deliberately does not do yet, in one place, and what comes next. Each item links
to where it is explained. These are known trade-offs of a portfolio project built to a
clear scope ([PLAN.md](PLAN.md)), recorded so they are not mistaken for oversights.

> TPS is a portfolio project. It uses a simulated payment provider and is not certified
> or intended to process real customer funds. Before any real financial operation, it
> would need an assessment of the applicable regulation, security controls, data
> protection obligations, contracts and operational resilience
> ([PLAN.md, section 11](PLAN.md#11-commercial-potential-and-limitations)).

## Known limitations

### Money and operations

- **No currency exchange, no partial reversals, no refunds, fees or incoming payments.**
  A payment cannot be reversed: once the provider paid, undoing it is a refund at the
  provider ([transactions.md](transactions.md#known-limitations),
  [payments.md](payments.md#known-limitations)).
- **No four-eyes approval.** Any operator can reverse any transaction, including their
  own, and one person can release a payment from reconciliation. Every such action
  records who did it and why ([transactions.md](transactions.md#known-limitations),
  [reconciliation.md](reconciliation.md#known-limitations)).
- **Reversals do not cascade**: each transaction is reversed on its own.
- **Holders cannot be edited** (name or document) ([ledger.md](ledger.md#known-limitations)).
- **One payment provider** (the simulator), **polled** rather than notified by webhooks,
  and reconciled **by reference only**, a whole day at a time
  ([payments.md](payments.md#known-limitations),
  [reconciliation.md](reconciliation.md#known-limitations)).

### Scale

- **Settlement accounts are serialization points.** Every deposit and withdrawal locks
  the settlement account of its currency; high-volume systems split such accounts
  ([ledger.md](ledger.md#known-limitations), [testing.md](testing.md#performance-baseline)).
- **The ledger verification scans the whole ledger**, fine at this project's volumes.
- **The login rate limit is per instance, in memory**: several instances would need a
  shared store ([security.md](security.md#known-limitations)).

### Security

- **Tokens cannot be revoked** before they expire (30 minutes), and there are **no refresh
  tokens**: the dashboard asks to sign in again after 30 minutes. Their design is ready
  for v2 ([ADR 0014](adr/0014-react-dashboard.md), [security.md](security.md#known-limitations)).
- **No password reset by an administrator**: a user who forgets their password needs a
  new account.
- **Only login is rate limited**; other operations need a valid token.

### The public demo

- **It sleeps.** After 15 minutes without requests the free plan stops the container; the
  next request waits about a minute and a half. Meanwhile the payment worker and the
  daily reconciliation do not run ([deployment.md](deployment.md#free-plan-behaviour)).
- **Its users are public.** A visitor can lock `operator.demo` or `auditor.demo` with
  failed logins (it unlocks by itself after 15 minutes) or change its password, which,
  without an administrative password reset, needs a [reset of the
  demo](deployment.md#reset-the-demo).
- **Visitors' data accumulates** until a manual reset; when the free database is full,
  writes fail.
- **The JVM settings are fixed in the image** (for 512 MB and a tenth of a CPU, with an
  AOT cache): a larger deployment would rebuild the image with its own
  ([configuration.md](configuration.md#jvm-and-container)).

### The dashboard

- **Operators and auditors only.** User administration, the ledger's own accounts and
  verification, the audit trail and reconciliation have no pages yet: they are used
  through the API ([frontend.md](frontend.md)).
- **The account picker lists the first 100 active accounts**; any other is found by
  typing its whole account number.
- **English only**, and amounts in the `en-US` format.
- **The token lives in the tab** (`sessionStorage`): a new tab asks to sign in again, and
  an injected script could read it; the Content Security Policy is the defence
  ([ADR 0014](adr/0014-react-dashboard.md)).

### Operations

- **No metrics or alerting.** The platform keeps the JSON logs, and the log events worth
  alerting on are named ([ADR 0011](adr/0011-audit-trail-and-operational-logs.md)), but
  nothing watches them yet.
- **The audit trail is never archived**: it grows without limit.
- **One instance.** The application is stateless and could run several, but the demo
  runs one, and the login rate limit would need a shared store.

### Testing

The limits of the test suite itself (the performance baseline is not a load test, ZAP
does not follow business flows, ...) are listed in
[testing.md](testing.md#known-limitations).

## Roadmap

### v1 is complete

Phase 10, the last of the plan ([PLAN.md](PLAN.md#phase-10--react-dashboard-v1-completion)),
added the React + TypeScript dashboard ([frontend.md](frontend.md)): login, holders and
accounts, deposits, withdrawals, transfers and reversals, transaction and payment
monitoring, built and tested in CI and deployed by the same pipeline. Version 1.0.0 is
the backend and the dashboard together.

### After v1

A follow-up plan will choose among these, written after v1 ([PLAN.md](PLAN.md)):

- **Money:** refunds of payments, fees, incoming payments, currency exchange.
- **Controls:** four-eyes approval of reversals and payment releases; administrative
  password reset; token revocation; refresh tokens (designed in ADR 0014).
- **Integrations:** a real payment provider behind the existing ports, webhooks instead
  of polling, statement files.
- **Operations:** metrics and alerting, audit trail archiving, several instances with a
  shared rate limit store.
- **Interfaces:** reconciliation, administration, ledger and audit pages in the
  dashboard.
