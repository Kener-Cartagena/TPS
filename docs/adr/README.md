# Architecture Decision Records

An ADR captures one significant architectural decision: its context, the
decision itself, and its consequences. ADRs are never rewritten after they are
accepted — if a decision changes, a new ADR supersedes the old one.

| ADR | Title | Status |
|---|---|---|
| [0001](0001-modular-monolith.md) | Modular monolith with Spring Modulith | Accepted |
| [0002](0002-postgresql-and-flyway.md) | PostgreSQL with Flyway migrations | Accepted |
| [0003](0003-branching-and-commit-conventions.md) | Branching model and commit conventions | Accepted |
| [0004](0004-api-conventions-and-error-format.md) | REST API conventions and error format | Accepted |
| [0005](0005-authentication-and-authorization.md) | Authentication and authorization | Accepted |
| [0006](0006-double-entry-ledger.md) | Double-entry ledger and customer accounts | Accepted |
| [0007](0007-transaction-engine-and-idempotency.md) | Transaction engine and idempotency | Accepted |
| [0008](0008-transfers-and-reversals.md) | Internal transfers and reversals | Accepted |
| [0009](0009-payments-and-provider-integration.md) | Payments and provider integration | Accepted |
| [0010](0010-reconciliation-with-provider-statements.md) | Reconciliation with the provider's statements | Accepted |
| [0011](0011-audit-trail-and-operational-logs.md) | Audit trail and operational logs | Accepted |
| [0012](0012-testing-strategy-quality-gates-and-hardening.md) | Testing strategy, quality gates and hardening | Accepted |
| [0013](0013-deployment-and-continuous-delivery.md) | Deployment and continuous delivery | Accepted |
| [0014](0014-react-dashboard.md) | React dashboard | Accepted |

New ADRs: copy the structure of an existing one, use the next number, and add
it to this table.
