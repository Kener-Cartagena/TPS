# Frontend: the TPS dashboard

The back-office web console of TPS, in [`frontend/`](../frontend): React 19, TypeScript 7,
Vite 8, Mantine. It uses the REST API like any other client, with the same tokens,
permissions, idempotency keys and error codes. Why it is built this way:
[ADR 0014](adr/0014-react-dashboard.md).

## What it does

| Page | Who sees it | What it shows and does |
|---|---|---|
| **Login** | everyone | Sign in; the demo users can be picked with one click. Says why a session ended (expired) |
| **Home** | everyone | Latest transactions and payments waiting for the provider; shortcuts to operate |
| **Holders** | `ACCOUNT_READ` | Holders, found by document number; register one (`ACCOUNT_CREATE`); a holder's accounts; open an account in HNL or USD |
| **Accounts** | `ACCOUNT_READ` | Accounts by status; an account's balance and available balance, its movements (ledger entries) and status history; suspend, reactivate or close it with a reason (`ACCOUNT_STATUS_CHANGE`) |
| **Operations** | `DEPOSIT_EXECUTE`, `WITHDRAWAL_EXECUTE` or `TRANSFER_EXECUTE` | Deposit, withdraw, transfer between accounts of the same currency. Shows the result, a retry that moved nothing, or the rejection and the transaction that recorded it |
| **Transactions** | `TRANSACTION_READ` | Filter by account, type and status; a transaction's details, status history, reversals; reverse it with a reason (`TRANSACTION_REVERSE`) |
| **Payments** | `TRANSACTION_READ` | Payments by status; a payment's provider attempts, followed live while the provider has not answered; new payment (`PAYMENT_EXECUTE`), with the simulator's scenarios explained |
| **My profile** | everyone | Who you are and your role; change your password |

A user only sees the menu entries, pages and buttons their role allows (copied from
[`Role.java`](../backend/src/main/java/io/github/kenercartagena/tps/identity/domain/Role.java),
and tested against it); the API checks every permission again. Lists keep their page and
filters in the URL, so a filtered list can be shared or reloaded.

When the backend is asleep (the free demo, [deployment.md](deployment.md#free-plan-behaviour)),
the dashboard waits for it and says so, instead of failing.

## Run it

Needs Node.js 26 ([`.nvmrc`](../frontend/.nvmrc)) and a running backend.

```bash
docker compose --profile app up -d --wait     # PostgreSQL + the backend on :8080 (README)
bash scripts/demo.sh                          # optional: demo users and data
cd frontend
npm ci
npm run dev                                   # http://localhost:5173
```

The development server forwards `/api` and `/actuator` to the backend, so the browser
sees one origin and CORS does not take part. Another backend: `TPS_BACKEND_URL=https://...
npm run dev`. Local users: `admin` / `admin-local-password`, and the demo users of the
[README](../README.md#try-it) once `scripts/demo.sh` has run.

## Commands

All in `frontend/`:

| Command | What it does |
|---|---|
| `npm run dev` | Development server with hot reload, on :5173 |
| `npm run build` | Type check and production build into `dist/` |
| `npm run preview` | Serves `dist/` on :4173, as the hosting would |
| `npm test` / `npm run test:watch` | Unit and component tests (Vitest), once or on every change |
| `npm run coverage` | The tests with coverage; fails under 80 % of lines. Report: `coverage/index.html` |
| `npm run e2e` | End-to-end tests (below) |
| `npm run lint` | oxlint, with the type-aware rules and the folder boundaries |
| `npm run typecheck` | `tsc -b` over the app, the tests and the configuration |
| `npm run format` / `format:check` | Prettier |
| `npm run api:types` | Regenerates the API types from [`docs/api/openapi.json`](api/openapi.json) |
| `npm run check` | Everything CI's *Frontend build and test* runs: format, lint, types, coverage |

## Configuration

| Setting | Where | Default |
|---|---|---|
| `VITE_API_BASE_URL` | when building | the page's own origin. The deployed dashboard is built with the demo's API address; the address also goes into the page's Content Security Policy, the only place it may call |
| `TPS_BACKEND_URL` | `npm run dev` | `http://localhost:8080`: where the development server forwards `/api` |
| `TPS_API_URL` | `npm run e2e` | `http://localhost:8080`: the backend the end-to-end tests use |

The API must allow the dashboard's origin: `TPS_SECURITY_CORS_ORIGINS` on the backend
([configuration.md](configuration.md), [security.md](security.md#browsers-and-cors)).
`docker-compose.yml` allows `http://localhost:4173` and `http://localhost:5173`.

## How the code is organised

```
frontend/
├── src/
│   ├── app/            Assembly: routes, layout and menu, providers, route guards
│   ├── features/       One folder per feature: api.ts (queries and mutations),
│   │   ├── accounts/   components/, pages/, its tests, and index.ts (what others use)
│   │   ├── auth/
│   │   ├── operations/
│   │   ├── payments/
│   │   └── transactions/
│   ├── shared/         Used by every feature, knows none of them
│   │   ├── api/        Typed client, errors, idempotency keys; generated/ is not edited
│   │   ├── auth/       Session, permissions, the auth provider
│   │   ├── format/     Money, dates, statuses
│   │   └── ui/         Small shared components
│   └── test/           Test helpers: MSW server, fixtures, render with the router
├── e2e/                Playwright end-to-end tests
├── tools/api-types/    The API types generator, with its own dependencies
└── vercel.json         Hosting: rewrites, security headers, Git builds off
```

Rules the lint enforces: a feature uses another only through its `index.ts`
(`@/features/accounts`), never its files; `shared` imports no feature and not `app`.

### Calling the API

The client in [`shared/api/client.ts`](../frontend/src/shared/api/client.ts) is typed from
the OpenAPI snapshot: paths, parameters, bodies and responses are checked by the compiler.
It adds the session's token to every request, and ends the session on a `401`. Every
call goes through a TanStack Query hook in the feature's `api.ts`; a failed call is an
`ApiError` with the problem's `status`, `code`, `detail`, `requestId`, field errors and
the `transactionId` of a rejected operation. [`problem.ts`](../frontend/src/shared/api/problem.ts)
turns the codes into the messages shown.

When the API changes: update the snapshot (the backend's *API contract* job says how),
then `npm run api:types`, and commit both. CI fails if the types are older than the
snapshot.

### Forms that move money

Each one holds an `Idempotency-Key` ([`idempotency.ts`](../frontend/src/shared/api/idempotency.ts))
until a definitive answer: after a lost answer, a `503` or a `409`, pressing the button
again sends the same key, and the API returns the first result instead of moving the
money twice. After a success or a rejection the next submission gets a new key.

### Adding a page

1. The page in `features/<feature>/pages/`, exported from the feature's `index.ts`.
2. Its route in [`app/routes.tsx`](../frontend/src/app/routes.tsx), under the
   `RequirePermission` it needs; a menu entry in
   [`app/layout/navigation.ts`](../frontend/src/app/layout/navigation.ts) if it is one.
3. A test in the feature's test file: render it with `renderApp(path, { role })`, answer
   its requests with MSW handlers, and use it through labels and roles.

## Tests

**Unit and component tests** (`*.test.ts(x)` next to the code): Vitest in jsdom. Pages are
rendered through the real router and providers; the API is answered by
[MSW](https://mswjs.io) at the network level, so the real client, hooks and error
handling run. They check what a user sees and what is sent: the idempotency key kept
after a lost answer, a rejection linked to its transaction, a field error placed on its
field, menus per role, a session ending on `401`. An unanswered request fails the test.

**End-to-end tests** ([`e2e/`](../frontend/e2e)): Playwright drives Chromium through the
production build (`vite build` + `vite preview` on :4173) against a real backend, across
origins, so CORS is part of the test:

- an operator registers a holder, opens two accounts, deposits, transfers, follows the
  transfer to its transaction, pays a bill that the simulated provider approves later
  (beneficiary ending in `9002`), and finds the balance the ledger should have;
- an auditor reads but cannot operate;
- a session survives a reload and ends on sign-out.

```bash
docker compose --profile app up -d --wait     # the backend, as in CI
cd frontend
npx playwright install chromium               # once
npm run e2e
```

Before the tests, the administrator creates the demo users (kept if they exist); every
run creates its own holder and accounts, so it can run again on the same database. On
failure, `npx playwright show-report` shows each step, with screenshots and the network.
`SCREENSHOTS=1 npm run e2e` also saves the README's screenshots to `docs/images/`.

## In CI and in production

[Frontend CI](../.github/workflows/frontend-ci.yml) runs *Frontend build and test*
(format, lint, types, API types up to date, tests with coverage, build) and *Frontend
E2E* (the backend image with docker compose, then Playwright). Each runs only when what
it checks changed ([ci-cd.md](ci-cd.md#what-runs-for-each-change)).

A release deploys the dashboard after the API: built from the release's tag with the
demo's API address, published to Vercel, and checked
([deployment.md](deployment.md#5-the-dashboard-vercel)).
