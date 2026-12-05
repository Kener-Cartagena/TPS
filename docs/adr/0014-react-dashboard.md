# ADR 0014 — React dashboard

- **Status:** Accepted
- **Date:** 2026-12-04

## Context

Until Phase 10, TPS could only be used through its REST API: Swagger UI, curl or
`scripts/demo.sh`. That proves the backend, but nobody can *see* the system the way its
users would: an operator opening accounts and moving money, an auditor following a
payment. Phase 10 adds a back-office dashboard and completes v1.

The constraints:

- **Simple, but complete.** v1 closes the plan: login, accounts and holders, deposits,
  withdrawals, transfers and reversals, transaction and payment monitoring. Anything
  more (reconciliation screens, administration, refresh tokens) waits for a v2 plan.
- **Free hosting**, like the backend (ADR 0013), and on a platform worth learning.
- **The backend does not change shape.** It already has a reviewed OpenAPI contract,
  bearer tokens, RFC 9457 problems and idempotency keys; the dashboard uses them as any
  client would. The only backend change is CORS.
- **Learning.** The author's first React + TypeScript application: the tools should be
  the current mainstream ones, and every decision visible.

## Decision

1. **Stack: React 19, TypeScript 7, Vite 8.** Vite's official React + TypeScript
   template, so the setup is the documented one. On top of it:
   - **Mantine** for the components (tables, forms, modals, notifications, dark mode):
     a complete library, so v1 spends its time on the system, not on CSS.
   - **React Router** (data router, one lazily loaded file per feature).
   - **TanStack Query** for everything read from the API: caching, refetching after a
     change, polling a payment while the provider has not answered.
   - **react-hook-form + zod** for forms, validated before sending with the same rules as
     the API; the API's field errors are placed on their fields.
   - **openapi-fetch**, typed by **openapi-typescript** from the reviewed snapshot
     `docs/api/openapi.json`. A request or a response the API does not have does not
     compile. openapi-typescript still needs TypeScript 5's JavaScript API, which
     TypeScript 7 (native) does not have, so the generator lives apart in
     `frontend/tools/api-types` with its own lock file; CI regenerates the types and
     fails if they differ from the committed ones.

2. **Code organised by feature.** `src/features/<feature>` (accounts, operations,
   transactions, payments, auth) each with its API hooks, components and pages, and one
   public `index.ts`; `src/shared` (API client, session, formatting, UI pieces) knows no
   feature; `src/app` assembles them (routes, layout, providers). The lint enforces it:
   a feature cannot reach into another's files, `shared` cannot import a feature.

3. **Lint with oxlint, not ESLint.** typescript-eslint also needs TypeScript's JavaScript
   API. oxlint is the linter Vite's template now ships; with `oxlint-tsgolint` it runs
   the type-aware rules (floating promises, unsafe calls) on TypeScript 7. Formatting is
   Prettier's.

4. **Hosting: Vercel (Hobby plan), deployed from GitHub Actions.** The dashboard is a
   static single-page application. Vercel serves it from a CDN with HTTPS, rewrites every
   path to `index.html` (deep links work) and sets security headers, all declared in
   `frontend/vercel.json`. Vercel's own Git builds are turned off: the dashboard is built
   by `deploy.yml` **from the release's tag**, after the backend of that version is
   deployed and checked, and published with `vercel deploy --prebuilt`. Releasing stays
   one action (the tag), the dashboard and its API always have the same version, and a
   rollback rolls both back. GitHub Pages was the alternative: free too, but no rewrites
   (deep links answer 404) and no headers.

5. **Two origins, and CORS.** The dashboard (`*.vercel.app`) calls the API
   (`*.onrender.com`) directly. The API allows exactly the origins listed in
   `TPS_SECURITY_CORS_ORIGINS`, none by default, no credentials, only the methods and
   headers the dashboard uses ([security.md](../security.md#browsers-and-cors)).
   Proxying the API through Vercel would avoid CORS, but the sleeping backend needs up to
   a minute and a half to answer its first request, longer than a proxy waits; and the
   API is public anyway.

6. **The session: the access token in `sessionStorage`.** The login returns a 30-minute
   JWT; the dashboard keeps it in the tab's `sessionStorage` (gone when the tab closes,
   not shared between tabs) and sends it as `Authorization: Bearer`. A `401` ends the
   session and returns to the login page, saying why; a banner warns two minutes before
   expiry. Because no cookie is involved, CSRF is not possible. A script injected into
   the page could read the token, so the page allows none: a strict Content Security
   Policy (scripts only from its own origin, calls only to its API), React's escaping,
   and no raw HTML.

   **No refresh tokens in v1.** Designed for v2: a refresh token in an `HttpOnly`,
   `Secure`, `SameSite` cookie scoped to the token endpoint, stored hashed on the server,
   rotated on every use, with reuse detection revoking the family. That needs CORS with
   credentials and CSRF protection on that endpoint, which is why it is a design of its
   own and not part of v1.

7. **Permissions mirror the backend, which still decides.** The dashboard hides what a
   role cannot do (menu items, buttons, pages), from a copy of `Role.java`'s permissions;
   a test reads `Role.java` and fails if the copy drifts. The API enforces every
   permission regardless.

8. **Money operations are safe to retry from the screen.** Each form holds one
   `Idempotency-Key` until it gets a definitive answer. A lost answer (network error),
   `503` or `409 CONCURRENT_MODIFICATION` keeps the key, so pressing the button again
   cannot move money twice; any other answer starts a new key. A rejection (`422`) links
   to the transaction that recorded it.

9. **Tests at two levels.**
   - **Component tests** (Vitest, Testing Library, jsdom): whole pages rendered through
     the real router and providers, the API mocked at the network level with MSW, used
     the way a person would (labels, roles, clicks). Coverage gate: 80 % of lines.
   - **End-to-end tests** (Playwright, Chromium): the production build against the real
     backend (docker compose), across origins, so CORS is exercised: an operator opens
     accounts, deposits, transfers and pays through the simulated provider; an auditor
     cannot operate; a session survives a reload and ends on sign-out.

10. **CI runs what a change touches.** A `changes` job in each workflow reads
    `.github/path-filters.yml`: a pull request that only touches the dashboard skips the
    backend's checks, one that only touches the docs runs only the docs check. The
    end-to-end tests run when either side changes. A push to `develop` or `main`, and any
    change to `.github`, run everything. Jobs are skipped with `if`, not workflows with
    `paths`, because a skipped job counts as passed for a required check and a workflow
    that never started does not.

11. **One version.** `frontend/package.json` carries the same version as
    `backend/pom.xml`; CI and the release check it. v1.0.0 is the first release with the
    dashboard.

## Consequences

- TPS can be used in a browser by anyone, with the published demo users; the API and
  Swagger UI stay as they were.
- The dashboard cannot drift from the API unnoticed: types come from the contract, the
  role copy is tested, the end-to-end tests run the real backend.
- A token stolen through an injected script would be usable for up to 30 minutes; the
  Content Security Policy is the defence. Sessions end after 30 minutes: signing in again
  is the price of not having refresh tokens yet.
- The first visit after the backend slept waits for it: the dashboard says so ("waking up
  the server") instead of failing.
- Two hosting platforms, two sets of settings: the dashboard's origin must be in Render's
  `TPS_SECURITY_CORS_ORIGINS`, and the deploy fails with that message if it is not.
- TypeScript 7 is new: the API type generator needs a second, older TypeScript, kept
  apart; when openapi-typescript supports TypeScript 7 it can move into the main project.
