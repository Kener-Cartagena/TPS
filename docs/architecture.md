# Architecture

How TPS is built and how it runs, in four diagrams: who uses it, where it runs, how it is
divided inside, and how a change reaches production. Each diagram shows only what is
implemented. The reasons behind each choice are in the [ADRs](adr/README.md); the
database is drawn in [database.md](database.md), and each financial operation step by
step in [transactions.md](transactions.md#sequence-a-transfer-and-its-retry),
[payments.md](payments.md#sequence-a-payment-the-provider-decides-later) and
[reconciliation.md](reconciliation.md#sequence-a-payment-whose-answer-was-lost).

## Context: who uses TPS

```mermaid
flowchart LR
    admin["👤 Administrator<br/><i>manages users and roles</i>"]
    operator["👤 Operator<br/><i>accounts, deposits, transfers,<br/>payments, reversals, reconciliation</i>"]
    auditor["👤 Auditor<br/><i>reads the ledger and the audit trail</i>"]

    tps["<b>TPS</b><br/>Transaction Processing System<br/>REST API · JWT · Problem Details"]
    dashboard["<b>TPS dashboard</b><br/>React, in the browser"]

    provider["🏦 Payment provider<br/><i>pays beneficiaries outside TPS,<br/>publishes a daily statement</i><br/>(simulated)"]

    operator --> dashboard
    auditor --> dashboard
    dashboard -->|HTTPS / JSON| tps
    admin -->|HTTPS / JSON| tps
    operator -.->|"HTTPS / JSON<br/>(Swagger UI, scripts)"| tps
    tps -->|"POST /payments<br/>GET /statements/{date}"| provider
```

Three roles, each with only the permissions its job needs (segregation of duties,
[security.md](security.md)): the administrator cannot move money, and the auditor can
only read. Operators and auditors work in the dashboard ([frontend.md](frontend.md)),
which calls the same API any client can; administrators use the API directly (the
dashboard has no administration pages yet). The payment provider is a separate system
TPS talks to over HTTP; in this
project it is simulated by the `simulator` module, which runs in the same application
but is reached over HTTP like an external one, with its own API key.

## Deployment: where it runs

```mermaid
flowchart LR
    user["👤 Browser, curl,<br/>Swagger UI"]

    subgraph vercel["Vercel (Hobby, CDN)"]
        dashboard["Dashboard<br/>static files: HTML, JS, CSS"]
    end

    subgraph render["Render (free web service, US East)"]
        proxy["HTTPS proxy<br/><i>TLS, X-Forwarded-*</i>"]
        subgraph container["Container · 512 MB · 0.1 CPU"]
            app["tps-backend<br/>Spring Boot 4 · Java 25<br/>prod profile, JSON logs"]
        end
    end

    subgraph neon["Neon (free, AWS US East)"]
        db[("PostgreSQL 18<br/>database tps")]
    end

    ghcr["GitHub Container Registry<br/>ghcr.io/kener-cartagena/tps-backend"]

    user -->|"HTTPS: loads the dashboard"| dashboard
    user -->|"HTTPS: API calls (CORS)"| proxy
    proxy -->|HTTP, PORT| app
    app -->|"JDBC + TLS (sslmode=require)"| db
    ghcr -.->|image pulled on each deploy| container
```

- One application instance, stateless: the only state is in PostgreSQL. Tokens are
  self-contained JWTs, so any instance could serve any request.
- The schema is created and upgraded by Flyway when the application starts.
- Render stops the container after 15 minutes without traffic and starts it again on the
  next request (about a minute and a half, thanks to the image's AOT cache:
  [ADR 0013](adr/0013-deployment-and-continuous-delivery.md)).
- The dashboard is static: the browser loads it from Vercel and then calls the API on
  Render directly; the API allows exactly the dashboard's origin
  ([security.md](security.md#browsers-and-cors)).
- Locally, `docker-compose.yml` runs the same image next to a PostgreSQL 18 container.

How to reproduce this deployment: [deployment.md](deployment.md).

## Modules: how the application is divided

TPS is a **modular monolith** ([ADR 0001](adr/0001-modular-monolith.md)): one Spring Boot
application, divided into business modules. Each is a package under
`io.github.kenercartagena.tps`; a module only uses another's public API (its root
package or a named interface), never its internals, and only the modules it declares.
`ModularityTests` fails the build otherwise.

```mermaid
flowchart TB
    subgraph business["Business modules"]
        reconciliation["<b>reconciliation</b><br/>statements, matching,<br/>discrepancies"]
        payments["<b>payments</b><br/>provider port + HTTP adapter,<br/>attempts, retries, worker"]
        transactions["<b>transactions</b><br/>engine, idempotency, lifecycle,<br/>transfers, reversals"]
        accounts["<b>accounts</b><br/>holders, accounts, status,<br/>holds"]
        ledger["<b>ledger</b><br/>double-entry journal,<br/>balances, verification"]
        audit["<b>audit</b><br/>append-only audit trail"]
    end

    simulator["<b>simulator</b><br/>simulated payment provider<br/><i>depends on nothing</i>"]

    subgraph foundation["Used by every module"]
        identity["<b>identity</b><br/>users, login (JWT),<br/>roles, permissions"]
        shared["<b>shared</b><br/>errors, money, web,<br/>audit event"]
    end

    reconciliation --> payments
    reconciliation --> transactions
    payments --> transactions
    transactions --> accounts
    transactions --> ledger
    accounts --> ledger

    payments -. "HTTP, like any client" .-> simulator
    reconciliation -. "HTTP, like any client" .-> simulator

    business --> foundation
```

- Solid arrows: a module calls another's public API, in one direction only:
  `reconciliation → payments → transactions → accounts → ledger`. Every business module
  also uses `identity`, only for the names of its permissions, and `shared`.
- `audit` depends on no other business module, and none depends on it: modules publish
  an `AuditEvent` (defined in `shared`) and `audit` stores it. Removing it would not
  break any other module.
- `simulator` depends on nothing, and nothing depends on it in code: `payments` and
  `reconciliation` reach it through HTTP, so replacing it by a real provider is a change
  of URL and key.

| Module | Responsibility | More |
|---|---|---|
| `shared` | Error categories and codes, money and currencies, API base paths, the audit event, global error handling, request id and user id in logs, OpenAPI metadata | [api-conventions.md](api-conventions.md) |
| `identity` | Users, login (JWT), roles and permissions, account lockout, login rate limit | [security.md](security.md) |
| `ledger` | Double-entry journal entries, ledger accounts and balances, verification | [ledger.md](ledger.md) |
| `accounts` | Account holders (DNI, RTN, passport), customer accounts with check-digit numbers, status and its history, holds | [ledger.md](ledger.md#customer-accounts) |
| `transactions` | The engine every money movement goes through: deposits, withdrawals, transfers, reversals, the money of payments, idempotency keys, lifecycle | [transactions.md](transactions.md) |
| `payments` | Payments to beneficiaries outside TPS: provider port and adapter, attempts, retries with backoff, background worker | [payments.md](payments.md) |
| `reconciliation` | Daily comparison of payments with the provider's statement, settling from it, discrepancies and their resolution | [reconciliation.md](reconciliation.md) |
| `audit` | Stores the audit events the other modules publish; read by auditors | [security.md](security.md#audit-trail) |
| `simulator` | A simulated payment provider: payments and daily statements, with scenarios chosen by the beneficiary's account number | [payments.md](payments.md#the-simulated-provider) |

Inside a module the code is layered the same way: `web` (controllers, request bodies),
`application` (use cases, database transactions, views), `domain` (entities and rules)
and, where a module talks to another system, `provider` (the HTTP adapters of the
payment provider) or `security` (identity's Spring Security setup). Only the root
package is the module's public API.

## Delivery: how a change reaches production

```mermaid
flowchart TB
    feature["feature/* branch"] -->|pull request| develop
    develop -->|"release pull request<br/>(Branch policy: only from develop)"| main
    main -->|"annotated tag vX.Y.Z"| r1

    ci["<b>On every push and pull request</b> (a pull request: only what it changes)<br/>Backend CI: build and test, coverage gate, Docker image,<br/>smoke test (demo scenarios), image scan, migration guard, API contract<br/>Frontend CI: lint, types, tests, build, end-to-end against the backend<br/>Security: CodeQL, dependency review · Docs check: links"]
    feature -.-> ci
    develop -.-> ci
    main -.-> ci

    subgraph release["release.yml, on the tag"]
        r1["GitHub Release<br/>jar + OpenAPI"] --> r2["image: build, scan (Trivy),<br/>push to GHCR, attest"]
        r2 --> r3["deploy.yml"]
    end

    r3 -->|"deploy hook + image,<br/>then smoke test"| demo["Public demo<br/>(Render)"]
    r3 -->|"then: dashboard built from the tag,<br/>vercel deploy, CORS checked"| dash["Dashboard<br/>(Vercel)"]
    rollback["Actions → Deploy → Run workflow<br/>with an earlier version"] -.->|rollback| demo
```

Nothing reaches `develop` or `main` without the required checks passing; nothing is
deployed without a tag on `main`; and a deployment is only reported successful after the
demo answers with the new version and passes every demo scenario. Details of every job:
[ci-cd.md](ci-cd.md).
