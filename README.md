# Transaction Processing System (TPS)

[![Backend CI](https://github.com/Kener-Cartagena/TPS/actions/workflows/backend-ci.yml/badge.svg?branch=main)](https://github.com/Kener-Cartagena/TPS/actions/workflows/backend-ci.yml)
[![Frontend CI](https://github.com/Kener-Cartagena/TPS/actions/workflows/frontend-ci.yml/badge.svg?branch=main)](https://github.com/Kener-Cartagena/TPS/actions/workflows/frontend-ci.yml)
[![Security](https://github.com/Kener-Cartagena/TPS/actions/workflows/security.yml/badge.svg?branch=main)](https://github.com/Kener-Cartagena/TPS/actions/workflows/security.yml)
[![Release](https://img.shields.io/github/v/release/Kener-Cartagena/TPS)](https://github.com/Kener-Cartagena/TPS/releases)
[![Dashboard](https://img.shields.io/badge/dashboard-live-brightgreen)](https://tps-dashboard-theta.vercel.app)
[![API](https://img.shields.io/badge/API-live-brightgreen)](https://tps-demo.onrender.com/swagger-ui.html)

A backend for processing financial transactions: customer accounts on a **double-entry
ledger**, deposits, withdrawals, transfers and reversals with **idempotent retries**,
payments through an external provider that **never pays twice or loses money** when the
provider times out, and **daily reconciliation** with the provider's statement. Built
with **Java 25**, **Spring Boot 4** and **PostgreSQL 18**, tested against a real
database, with a **React + TypeScript** back-office dashboard, and delivered by a CI/CD
pipeline to a public demo.

> TPS is a portfolio project. It uses a simulated payment provider and is not certified
> or intended to process real customer funds.

## Try it

**Dashboard:** <https://tps-dashboard-theta.vercel.app> · **API:**
<https://tps-demo.onrender.com/swagger-ui.html> (the API sleeps when idle: the first
request may take about a minute and a half; the dashboard says when it is waking it up).

| User | Password | Can |
|---|---|---|
| `operator.demo` | `operator-demo-password` | open accounts, move money, pay, reverse, reconcile |
| `auditor.demo` | `auditor-demo-password` | read the ledger, verify it, read the audit trail |

In the dashboard, pick a demo user on the login page. In Swagger UI: `POST /api/v1/auth/tokens` → *Try it out* → log in → copy `accessToken`
→ **Authorize** → paste it. The [demo guide](docs/demo.md) walks through eight
scenarios (idempotent retries, a refused transfer, a reversal, a payment whose answer is
lost and settled by reconciliation...), with real requests and responses, and
[`scripts/demo.sh`](scripts/demo.sh) runs them all.

| Operations | A payment the provider approves later |
|---|---|
| ![Transfer form in the dashboard](docs/images/dashboard-operations.png) | ![Payment followed until the provider answers](docs/images/dashboard-payment.png) |
| **An account: balance and movements** | **A transaction and its history** |
| ![Account with its balance and ledger movements](docs/images/dashboard-account.png) | ![Transfer with its status history](docs/images/dashboard-transaction.png) |

## What is worth looking at

| | How | Proof |
|---|---|---|
| **The books always balance** | Every movement is a double-entry journal entry. Debits = credits and non-negative balances are enforced in Java *and* by PostgreSQL (deferred constraint trigger, `CHECK`s); entries can never be updated or deleted | [`JournalEntryPropertyTests`](backend/src/test/java/io/github/kenercartagena/tps/ledger/domain/JournalEntryPropertyTests.java), [`LedgerDatabaseConstraintsTests`](backend/src/test/java/io/github/kenercartagena/tps/ledger/LedgerDatabaseConstraintsTests.java), [ADR 0006](docs/adr/0006-double-entry-ledger.md) |
| **A retry never moves money twice** | Required `Idempotency-Key`, unique per user in the database, with a SHA-256 fingerprint of the request: same key and request → the first result again; same key, other request → `422` | [`RequestFingerprintPropertyTests`](backend/src/test/java/io/github/kenercartagena/tps/transactions/domain/RequestFingerprintPropertyTests.java), [ADR 0007](docs/adr/0007-transaction-engine-and-idempotency.md) |
| **Correct under concurrency** | One fixed lock order (accounts `FOR SHARE`, then ledger accounts `FOR UPDATE`, by id): concurrent withdrawals never overdraw, opposite transfers never deadlock, a transaction is reversed once | [`TransactionConcurrencyTests`](backend/src/test/java/io/github/kenercartagena/tps/transactions/TransactionConcurrencyTests.java), [`PaymentConcurrencyTests`](backend/src/test/java/io/github/kenercartagena/tps/payments/PaymentConcurrencyTests.java) |
| **An unreliable provider** | The provider is never called inside a database transaction; the amount is held while it decides; a timeout never releases money; retries with backoff and jitter, the same reference every time | [payments.md](docs/payments.md), [ADR 0009](docs/adr/0009-payments-and-provider-integration.md) |
| **Reconciliation** | The provider's daily statement settles payments whose answer was lost, and every difference (missing, duplicated, another amount or status) is kept open for a person | [reconciliation.md](docs/reconciliation.md), [ADR 0010](docs/adr/0010-reconciliation-with-provider-statements.md) |
| **Tested beyond examples** | Property-based tests over thousands of generated inputs, a model-based test of random sequences of operations through the API, injected failures, a database cut off and brought back, hostile input; 90 % line coverage gate | [`RandomOperationsTests`](backend/src/test/java/io/github/kenercartagena/tps/RandomOperationsTests.java), [`FailureAndRecoveryTests`](backend/src/test/java/io/github/kenercartagena/tps/FailureAndRecoveryTests.java), [testing.md](docs/testing.md) |
| **Modular monolith** | Nine modules with declared dependencies; using another module's internals fails the build | [`ModularityTests`](backend/src/test/java/io/github/kenercartagena/tps/ModularityTests.java), [architecture.md](docs/architecture.md) |
| **Delivered, not just built** | Every pull request runs the production image through the demo scenarios; a tag publishes a scanned, attested image and deploys it, then the dashboard; a rollback is one form | [ci-cd.md](docs/ci-cd.md), [ADR 0013](docs/adr/0013-deployment-and-continuous-delivery.md) |
| **A dashboard that cannot drift from the API** | Types generated from the reviewed OpenAPI contract; one idempotency key per money form, kept after a lost answer; end-to-end tests in a real browser against the real backend, across origins | [frontend.md](docs/frontend.md), [ADR 0014](docs/adr/0014-react-dashboard.md) |

## Tech stack

| Area | Technology |
|---|---|
| Language and framework | Java 25, Spring Boot 4 (Web MVC, Data JPA, Validation, Actuator) |
| Security | Spring Security 7: stateless JWT (OAuth 2.0 resource server), method security, bcrypt, login rate limiting |
| Architecture | Modular monolith with Spring Modulith (boundaries verified in tests) |
| Database | PostgreSQL 18, Flyway migrations, Hibernate (validate only) |
| API | REST, RFC 9457 Problem Details, OpenAPI 3 with springdoc (Swagger UI) |
| Testing | JUnit 6, Testcontainers, jqwik (property-based), JaCoCo (coverage gate), PIT (mutation), k6 (performance), OWASP ZAP |
| Dashboard | React 19, TypeScript 7, Vite 8, Mantine, React Router, TanStack Query, react-hook-form + zod, openapi-fetch |
| Dashboard testing | Vitest, Testing Library, MSW, Playwright; oxlint, Prettier |
| Delivery | Docker (layered image, Java AOT cache), GitHub Actions, GitHub Container Registry, Render, Neon, Vercel |
| Supply chain | CodeQL, Trivy, Dependabot, dependency review, build provenance attestations |

## Architecture

```mermaid
flowchart LR
    client["Operator, auditor,<br/>administrator"] -->|browser| dashboard["Dashboard<br/>(React, on Vercel)"]
    dashboard -->|HTTPS + JWT, CORS| api
    client -.->|"HTTPS + JWT<br/>(Swagger UI, scripts)"| api
    subgraph tps["TPS — one Spring Boot application"]
        api["REST API"] --> modules["reconciliation → payments → transactions<br/>→ accounts → ledger<br/>+ identity, audit, shared"]
    end
    modules -->|JDBC| db[("PostgreSQL 18")]
    modules -->|HTTP| provider["Payment provider<br/>(simulated)"]
```

Business modules call each other in one direction only, and each owns its tables. The
diagrams of the context, the deployment, the modules and the pipeline are in
[architecture.md](docs/architecture.md); the database in [database.md](docs/database.md);
each financial operation step by step in its own document (below).

## Run it

### The published image (only Docker needed)

```bash
git clone https://github.com/Kener-Cartagena/TPS.git && cd TPS
export TPS_BACKEND_IMAGE=ghcr.io/kener-cartagena/tps-backend:latest
docker compose --profile app pull backend          # download the released image
docker compose --profile app up --no-build --wait  # PostgreSQL + that image
bash scripts/demo.sh      # optional: the demo scenarios (needs curl and jq)
```

It starts PostgreSQL and the released image with the `prod` profile on
<http://localhost:8080> ([Swagger UI](http://localhost:8080/swagger-ui.html)), with
throwaway local settings. The local administrator is `admin` /
`admin-local-password`; `scripts/demo.sh` creates the two demo users.

### From the source code (Java 25 and Docker)

```bash
cp .env.example .env          # optional: local settings
docker compose up -d          # PostgreSQL only
cd backend && ./mvnw spring-boot:run      # dev profile; mvnw.cmd on Windows
```

Flyway creates the schema on startup. `docker compose --profile app up --build` builds
and runs the image instead.

### The dashboard (Node.js 26)

```bash
cd frontend && npm ci && npm run dev      # http://localhost:5173, uses the API on :8080
```

Commands, structure and tests: [frontend.md](docs/frontend.md).

### The tests

```bash
cd backend && ./mvnw verify
cd frontend && npm run check && npm run e2e   # e2e needs the backend running (frontend.md)
```

The backend's take about three minutes; Docker must be running (Testcontainers starts
PostgreSQL). They fail if line coverage drops under 90 % or branch coverage under 80 %
(the dashboard's: under 80 % of lines). The slower suites
(mutation testing, performance baseline, security scan): [testing.md](docs/testing.md#how-to-run-each-suite).

### Your own deployment

The demo runs on free plans (Render and Neon), deployed by GitHub Actions. To set up the
same: [deployment.md](docs/deployment.md); every setting: [configuration.md](docs/configuration.md).

## API at a glance

All endpoints are under `/api/v1`, authenticated with `Authorization: Bearer <token>`.
Operations that move money require an `Idempotency-Key` header. Errors are
[RFC 9457 Problem Details](https://www.rfc-editor.org/rfc/rfc9457) with a stable `code`
to branch on, and the `requestId` that also appears in the logs:

```json
{
  "type": "about:blank",
  "title": "Unprocessable Content",
  "status": 422,
  "detail": "The account does not have enough funds for this operation.",
  "instance": "/api/v1/transfers",
  "code": "INSUFFICIENT_FUNDS",
  "transactionId": "01a24284-97af-776c-a5ee-5fbc120f19b8",
  "requestId": "baa584d7-ee9e-49e0-b146-927014a00dc7",
  "timestamp": "2026-12-04T19:25:15.577Z"
}
```

Reference: Swagger UI, or the OpenAPI snapshot [docs/api/openapi.json](docs/api/openapi.json)
(checked in CI: the API cannot change by accident). Rules: [api-conventions.md](docs/api-conventions.md).

## Documentation

| Document | What it explains |
|---|---|
| [demo.md](docs/demo.md) | The eight demo scenarios, with real requests and responses |
| [frontend.md](docs/frontend.md) | The dashboard: pages, how to run and test it, how its code is organised |
| [architecture.md](docs/architecture.md) | Context, deployment, modules and delivery, as diagrams |
| [database.md](docs/database.md) | The schema, and what PostgreSQL itself guarantees |
| [ledger.md](docs/ledger.md) | Accounts and the double-entry ledger |
| [transactions.md](docs/transactions.md) | The transaction engine: lifecycle, idempotency, transfers, reversals, concurrency |
| [payments.md](docs/payments.md) | Payments: holds, provider answers, retries, the simulated provider |
| [reconciliation.md](docs/reconciliation.md) | Statements, matching rules, discrepancies and their resolution |
| [security.md](docs/security.md) | Roles, permissions, authentication, the audit trail |
| [api-conventions.md](docs/api-conventions.md) | REST and error format rules |
| [testing.md](docs/testing.md) | Testing strategy, financial invariants and the tests that prove them |
| [ci-cd.md](docs/ci-cd.md) | Every CI check, and how a release reaches the demo |
| [deployment.md](docs/deployment.md) | Setting up and operating the deployment: deploy, roll back, reset |
| [configuration.md](docs/configuration.md) | Profiles and every environment variable |
| [limitations-and-roadmap.md](docs/limitations-and-roadmap.md) | What TPS does not do yet, and what comes next |
| [adr/](docs/adr/README.md) | The 14 architecture decisions, with their context and consequences |
| [PLAN.md](docs/PLAN.md) | The development plan, phase by phase |

## Repository layout

```
.
├── backend/                 Spring Boot application (Maven)
│   ├── src/main/java/       Code, one package per business module
│   ├── src/main/resources/  Configuration per profile, Flyway migrations
│   ├── src/test/            Tests (unit, property-based, integration, security, failure), k6 script
│   └── Dockerfile           Multi-stage, layered production image with an AOT cache
├── frontend/                React + TypeScript dashboard (Vite)
│   ├── src/                 app/ (routes, layout), features/ (one per area), shared/
│   ├── e2e/                 Playwright end-to-end tests
│   └── vercel.json          Hosting: rewrites and security headers
├── docs/                    Documentation, ADRs, API contract snapshot
├── scripts/demo.sh          The demo scenarios, also run by CI and after every deploy
├── .github/workflows/       CI (backend, frontend, security, docs), release and deployment
├── .github/scripts/         Scripts used by the workflows
└── docker-compose.yml       Local PostgreSQL, and the backend image
```

## Status and roadmap

| Phase | Scope | Status |
|---|---|---|
| 0 | Project foundation and architecture | ✅ Done |
| 1 | Core backend and API foundation | ✅ Done |
| 2 | Identity, security and access control | ✅ Done |
| 3 | Accounts and financial ledger | ✅ Done |
| 4 | Transaction processing engine | ✅ Done |
| 5 | Internal transfers and reversals | ✅ Done |
| 6 | Payment processing and simulated integrations | ✅ Done |
| 7 | Reconciliation and operational reliability | ✅ Done |
| 8 | Advanced testing and security hardening | ✅ Done |
| 9 | Deployment and portfolio presentation | ✅ Done |
| 10 | React + TypeScript dashboard (v1) | ✅ Done |

Version 1.0.0 completes the plan. What TPS deliberately does not do yet, and what comes
after v1: [limitations-and-roadmap.md](docs/limitations-and-roadmap.md). Each phase is a
[release](https://github.com/Kener-Cartagena/TPS/releases).

## Contributing

The branching model, commit conventions and release steps are in
[CONTRIBUTING.md](CONTRIBUTING.md).
