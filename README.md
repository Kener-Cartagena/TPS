# Transaction Processing System (TPS)

[![Backend CI](https://github.com/Kener-Cartagena/TPS/actions/workflows/backend-ci.yml/badge.svg?branch=develop)](https://github.com/Kener-Cartagena/TPS/actions/workflows/backend-ci.yml)
[![Security](https://github.com/Kener-Cartagena/TPS/actions/workflows/security.yml/badge.svg?branch=develop)](https://github.com/Kener-Cartagena/TPS/actions/workflows/security.yml)

A backend platform for processing financial transactions — accounts, a
double-entry ledger, internal transfers, payments through simulated providers,
reversals, and reconciliation — built with **Java 25** and **Spring Boot 4**.

> **Status: Phase 8 — advanced testing and security hardening.** Deposits,
> withdrawals, transfers and payments move money through a transaction engine with a
> controlled lifecycle, idempotent retries (`Idempotency-Key`: a retry never moves
> money twice), account status and funds rules, and a fixed lock order that stays
> correct under concurrency. Payments go to a provider over HTTP, never inside a
> database transaction: their money is held while the provider decides, and a
> timeout or provider error never releases it — TPS asks again, with backoff, until
> it gets a final answer. Every day TPS reconciles its payments with the provider's
> statement: it settles the payments whose answer was lost, and reports every
> difference (missing, duplicated, another amount, a contradicting status) for a
> person to resolve. Logins, denied access and administrative changes are kept in an
> append-only audit trail. A completed operation is corrected by a reversal, never by
> changing or deleting history, and every movement is a balanced, immutable entry in
> a double-entry ledger, enforced by the application and by PostgreSQL itself. Beyond
> the cases written by hand, property-based and model-based tests check these rules
> against thousands of random operations, failures are injected in the middle of
> operations, the database is cut off and brought back, and the API is attacked by
> tests and by OWASP ZAP; see [docs/testing.md](docs/testing.md). See the
> [roadmap](#roadmap).
>
> TPS is a portfolio project. It uses simulated financial providers and is not
> certified or intended to process real customer funds.

## Tech stack

| Area | Technology |
|---|---|
| Language | Java 25 |
| Framework | Spring Boot 4 (Spring Web MVC, Spring Data JPA, Bean Validation, Actuator) |
| Security | Spring Security 7: stateless JWT (OAuth 2.0 resource server), method security, bcrypt |
| Architecture | Spring Modulith (module boundaries verified in tests) |
| API docs | OpenAPI 3 with springdoc-openapi (Swagger UI) |
| Database | PostgreSQL 18, Flyway migrations |
| Testing | JUnit 6, Spring Boot Test, Spring Security Test, Testcontainers, jqwik (property-based), JaCoCo (coverage gate), PIT (mutation testing), k6 (performance) |
| Build | Maven (wrapper included) |
| Infrastructure | Docker, Docker Compose, GitHub Actions, CodeQL, Trivy, OWASP ZAP, Dependabot |

## Architecture

TPS is a **modular monolith**: a single Spring Boot application divided into
business modules with enforced boundaries. Each module is a direct sub-package
of `io.github.kenercartagena.tps`; [Spring Modulith](https://spring.io/projects/spring-modulith)
fails the build if a module uses another module's internals.

| Module | Responsibility |
|---|---|
| `shared` | Cross-cutting building blocks: error categories and codes, API base paths, the audit event, global error handling, request id logging, clock, OpenAPI metadata |
| `identity` | Users, login (JWT), roles and permissions, account lockout — see [docs/security.md](docs/security.md) |
| `ledger` | General ledger: double-entry journal entries, balances, running balances, verification — see [docs/ledger.md](docs/ledger.md) |
| `accounts` | Account holders (DNI, RTN, passport), customer accounts with check-digit numbers, status and its history |
| `transactions` | Transaction engine: deposits, withdrawals, transfers, reversals and the money of payments, idempotency keys, lifecycle and status history — see [docs/transactions.md](docs/transactions.md) |
| `payments` | Payments to beneficiaries outside TPS: the provider port and its HTTP adapter, attempts, retries with backoff, background worker — see [docs/payments.md](docs/payments.md) |
| `reconciliation` | Daily reconciliation of payments with the provider's statement: matching rules, settling payments from the statement, discrepancies and their resolution, run history — see [docs/reconciliation.md](docs/reconciliation.md) |
| `audit` | The append-only audit trail: stores the audit events other modules publish, read by auditors — see [docs/security.md](docs/security.md#audit-trail) |
| `simulator` | A simulated payment provider (`/simulator/v1`): payments and a daily statement, with its own API key and scenarios chosen by the beneficiary account; depends on no module |

Dependencies only go one way: `reconciliation → payments → transactions → accounts →
ledger → shared`, and every business module uses `identity` only for its permission
names. Modules report what is worth auditing by publishing an event; the `audit` module
stores it, and nothing depends on it. The simulator is a stand-in for a system outside
TPS: nothing depends on it, and it depends on nothing.
Architectural decisions are documented as ADRs in [docs/adr](docs/adr/README.md),
and the REST rules in [docs/api-conventions.md](docs/api-conventions.md).

## Repository layout

```
.
├── backend/              Spring Boot application (Maven project)
│   ├── src/main/java/    Application code, organized by business module
│   ├── src/main/resources/
│   │   ├── application*.yml   Configuration per profile (dev, prod)
│   │   └── db/migration/      Flyway SQL migrations
│   ├── src/test/java/    Tests (unit, property-based, integration, security, failure)
│   ├── src/test/k6/      Performance baseline script (k6)
│   └── Dockerfile        Multi-stage production image
├── docs/
│   ├── PLAN.md           Development plan and phases
│   ├── api-conventions.md  REST API and error format rules
│   ├── security.md       Security model: roles, permissions, authentication
│   ├── ledger.md         Accounts and ledger: double entry, rules, endpoints
│   ├── transactions.md   Transaction engine: lifecycle, idempotency, concurrency
│   ├── payments.md       Payments: holds, provider answers, retries, the simulator
│   ├── reconciliation.md Reconciliation: statements, matching rules, discrepancies
│   ├── testing.md        Testing strategy, invariants and their tests, known limitations
│   ├── api/openapi.json  Reviewed snapshot of the API contract (checked in CI)
│   └── adr/              Architecture Decision Records
├── .github/
│   ├── workflows/        CI pipelines (GitHub Actions)
│   ├── scripts/          Scripts used by the pipelines (guards, smoke test, scans, summaries)
│   └── dependabot.yml    Automated dependency updates
└── docker-compose.yml    Local environment (PostgreSQL + optional backend)
```

## Getting started

### Prerequisites

- Java 25 (JDK)
- Docker (Docker Desktop on Windows/macOS)

Maven does not need to be installed — use the included wrapper (`./mvnw`,
or `mvnw.cmd` on Windows CMD/PowerShell).

### Run locally

```bash
# 1. Optional: customize local settings
cp .env.example .env

# 2. Start PostgreSQL
docker compose up -d

# 3. Run the application (dev profile is the default)
cd backend
./mvnw spring-boot:run
```

On startup the application connects to PostgreSQL, applies all Flyway
migrations and, on an empty database, creates the local administrator
**`admin` / `admin-local-password`** (throwaway local credentials). Then open:

| URL | What |
|---|---|
| <http://localhost:8080/swagger-ui.html> | Interactive API documentation (Swagger UI) |
| <http://localhost:8080/v3/api-docs> | OpenAPI 3 document (JSON) |
| <http://localhost:8080/actuator/health> | Health (`/liveness` and `/readiness` probes below it) |
| <http://localhost:8080/actuator/info> | Application name, version and Java runtime |

Every API call except login needs a token:

```bash
# Log in and copy "accessToken" from the response
curl -X POST http://localhost:8080/api/v1/auth/tokens   -H "Content-Type: application/json"   -d '{"username": "admin", "password": "admin-local-password"}'

# Call the API with it
curl http://localhost:8080/api/v1/users/me -H "Authorization: Bearer <accessToken>"
```

In Swagger UI, log in with `POST /api/v1/auth/tokens`, click **Authorize** and
paste the token. Roles, permissions and all endpoints:
[docs/security.md](docs/security.md).

The administrator only manages users (segregation of duties). To work with
accounts, create an `OPERATOR` (and an `AUDITOR` to read the ledger) with
`POST /api/v1/users`, log in as that user, then follow the examples in
[docs/ledger.md](docs/ledger.md#example-open-an-account-as-an-operator); to move
money, [docs/transactions.md](docs/transactions.md#example-a-deposit-and-its-retry-as-an-operator)
(and [a transfer and its reversal](docs/transactions.md#example-a-transfer-and-its-reversal),
or [a payment whose answer arrives too late](docs/payments.md#example-a-payment-whose-answer-arrives-too-late-as-an-operator));
to reconcile, [docs/reconciliation.md](docs/reconciliation.md#example-release-a-payment-the-provider-never-received).
Auditors read the audit trail at `GET /api/v1/audit-events`.

### Run everything in containers

```bash
docker compose --profile app up --build
```

This builds the backend image and runs it with the `prod` profile against the
PostgreSQL container, on <http://localhost:8080>. The backend container reports
`healthy` once its readiness probe (application + database) passes:
`docker compose ps`.

To check that the running image works end to end, as CI does (needs `curl` and
`jq`):

```bash
bash .github/scripts/smoke-test.sh
```

### Run the tests

```bash
cd backend
./mvnw verify
```

Tests start a real PostgreSQL instance with Testcontainers, so Docker must be
running. No local database is required. The build fails if line coverage drops under
90 % or branch coverage under 80 %. Mutation testing, the performance baseline and the
security scan run separately: see [docs/testing.md](docs/testing.md#how-to-run-each-suite).

## Configuration

| Profile | When | Database connection | Logs |
|---|---|---|---|
| `dev` (default) | Local development | Local Docker PostgreSQL (defaults in `application-dev.yml`) | Plain text, with request id and user id |
| `prod` | Docker image, deployments | Required environment variables, no defaults | JSON (Elastic Common Schema) |

Environment variables for deployments (`prod` profile):

| Variable | Required | Purpose |
|---|---|---|
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | Yes | Database connection (Spring Boot standard) |
| `TPS_SECURITY_JWT_SECRET` | Yes | Token signing key, Base64, at least 32 bytes (`openssl rand -base64 32`) |
| `TPS_SECURITY_BOOTSTRAP_ADMIN_USERNAME`, `TPS_SECURITY_BOOTSTRAP_ADMIN_PASSWORD` | First start only | Creates the first administrator when the database has no users |
| `TPS_PAYMENTS_PROVIDER_API_KEY`, `TPS_SIMULATOR_API_KEY` | Yes | The key TPS presents to the payment provider (for payments and statements), and the key the simulated provider expects (the same value) |

The application refuses to start if a required value is missing. All security
settings: [docs/security.md](docs/security.md#configuration); payment settings:
[docs/payments.md](docs/payments.md#configuration); reconciliation settings:
[docs/reconciliation.md](docs/reconciliation.md#configuration).

## API conventions

All endpoints live under `/api/v1`. Successful responses return the resource
itself; errors use [RFC 9457 Problem Details](https://www.rfc-editor.org/rfc/rfc9457)
with a stable `code` and the request id:

```json
{
  "type": "about:blank",
  "title": "Not Found",
  "status": 404,
  "detail": "The requested endpoint does not exist.",
  "instance": "/api/v1/unknown",
  "code": "NOT_FOUND",
  "requestId": "3f2a9c1e-6b1d-4a57-9f1e-2a4c8d0b7e11",
  "timestamp": "2026-11-23T18:04:12.345Z"
}
```

Every response carries an `X-Request-Id` header that also appears in the logs.
Requests are authenticated with `Authorization: Bearer <token>`; lists are
paginated (`?page=0&size=20`). Full rules:
[docs/api-conventions.md](docs/api-conventions.md).

## Continuous integration

Every push and pull request to `main` or `develop` runs
[Backend CI](.github/workflows/backend-ci.yml):

| Job | What it checks |
|---|---|
| **Build and test** | Compiles with Java 25, runs the full test suite (including database, concurrency and module boundary tests against PostgreSQL), publishes a *Test results* check, writes a tests and coverage summary on the run page, and uploads test and coverage (JaCoCo) reports as artifacts |
| **Build Docker image** | Builds the production image from `backend/Dockerfile` (not published) |
| **Migration guard** | Fails if a merged Flyway migration is modified, deleted or renamed, or if a new one is misnamed or out of order |
| **API contract** | After *Build and test*: fails if the code changes the REST API without updating the reviewed OpenAPI snapshot [docs/api/openapi.json](docs/api/openapi.json) |
| **Smoke test** | After *Build Docker image*: starts that image with PostgreSQL (`docker compose`, `prod` profile) and drives the real API — login, account, deposit, payments through the simulated provider (one completed by the background worker, one settled by reconciling the day with the provider's statement), balance |
| **Image scan** | After *Build Docker image*: scans that image with Trivy, sends the findings to the *Security* tab, and fails on a CRITICAL vulnerability that has a fix |

[Extended checks](.github/workflows/extended-checks.yml) are slower: they run every
Monday, on demand, and on pull requests to `main` (a release), and are not required:

| Job | What it checks |
|---|---|
| **Security scan (ZAP)** | Starts the production image and attacks the running API through its OpenAPI document, logged in; fails on a High risk alert |
| **Performance baseline (k6)** | Steady load on deposits, transfers, payments and reads; latency per operation in the run summary; fails if one gets much slower |
| **Mutation testing (PIT)** | How many deliberate bugs in the domain code the unit tests catch; reported per class, never failed on a score |

[Release](.github/workflows/release.yml) runs when a version tag (`vX.Y.Z`) is pushed:
it checks that the tag is on `main` and matches the backend version, builds the jar and
publishes the [GitHub Release](https://github.com/Kener-Cartagena/TPS/releases) with
generated notes, the jar and the OpenAPI document.

[Branch policy](.github/workflows/branch-policy.yml) runs on every pull request:
**Branch policy** fails if a pull request into `main` does not come from
`develop`, the only branch released into `main`.

[Security](.github/workflows/security.yml) runs on every push and pull request
to `main` or `develop`, and every Monday:

| Job | What it checks |
|---|---|
| **CodeQL** (`java-kotlin`, `actions`) | Static security analysis of the Java code and of the workflow files; findings appear in the *Security* tab |
| **Dependency review** | Pull requests only: fails if the PR adds a dependency with a known vulnerability (moderate or worse) |

Pull requests cannot be merged unless CI passes.
[Dependabot](.github/dependabot.yml) opens weekly pull requests to update Maven
dependencies, GitHub Actions and Docker base images.

## Roadmap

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
| 9 | Deployment and portfolio presentation | Planned |
| 10 | React + TypeScript dashboard | Planned |

Details for every phase: [docs/PLAN.md](docs/PLAN.md).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for the branching model and commit
conventions.
