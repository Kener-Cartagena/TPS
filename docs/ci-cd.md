# CI/CD

Every check a change goes through, and how a release reaches the public demo. All of it
runs on GitHub Actions; the workflow files in [`.github/workflows`](../.github/workflows)
explain each step in comments. Branching and release rules:
[CONTRIBUTING.md](../CONTRIBUTING.md) and [ADR 0003](adr/0003-branching-and-commit-conventions.md);
the delivery design: [ADR 0013](adr/0013-deployment-and-continuous-delivery.md).

```
 feature/* ──PR──► develop ──PR──► main ──tag vX.Y.Z──► Release ──► Docker image ──► Deploy
     └──────────────┴──────────────┘                    (GitHub      (GHCR, scanned,  (Render, smoke
        every push and pull request:                     Release)     attested)        test; then the
        Backend CI, Frontend CI, Security, Docs check                                  dashboard on Vercel)
```

## What runs for each change

A pull request runs only the checks of what it changes. Each workflow starts with a
*Changes* job that compares the pull request's files with
[`.github/path-filters.yml`](../.github/path-filters.yml); the other jobs run only if
their area changed, and are shown as skipped otherwise:

| If the pull request changes… | Runs |
|---|---|
| `backend/**`, `docker-compose.yml`, `.env.example`, `scripts/**` | Backend CI, CodeQL `java-kotlin`, Frontend E2E |
| `frontend/**` | Frontend build and test, Frontend E2E, CodeQL `javascript-typescript` |
| `docs/api/openapi.json` (the API contract) | Backend CI (*API contract*), Frontend CI (the API types), Docs check |
| `Role.java` (the permissions) | Backend CI and Frontend CI (a frontend test reads it) |
| `docs/**`, any `*.md` | Docs check |
| `.github/**` (workflows, their scripts, these filters) | Everything |

On a push to `develop` or `main` (the merge of a pull request), a tag or **Run workflow**,
everything runs, whatever changed: what lands on a protected branch is always checked
whole. *Branch policy* and *Dependency review* run on every pull request.

A skipped job counts as passed for a required check; that is why the filters skip jobs
(`if:`) instead of whole workflows (`on.pull_request.paths`): a workflow that never
started would leave its required checks waiting forever.

## On every push and pull request

[Backend CI](../.github/workflows/backend-ci.yml), on `main` and `develop`:

| Job | What it checks |
|---|---|
| **Build and test** | Compiles with Java 25 and runs the whole test suite (unit, property-based, integration against PostgreSQL with Testcontainers, concurrency, failure injection, security, module boundaries). Fails if line coverage drops under 90 % or branch coverage under 80 %. Publishes a *Test results* check, a tests and coverage summary on the run page, and the reports as artifacts |
| **Build Docker image** | Builds the production image from `backend/Dockerfile`, including its AOT cache training run (not published) |
| **Migration guard** | Fails if a merged Flyway migration is modified, deleted or renamed, or if a new one is misnamed or out of order |
| **API contract** | After *Build and test*: fails if the code changes the REST API without updating the reviewed OpenAPI snapshot [`docs/api/openapi.json`](api/openapi.json) |
| **Smoke test** | After *Build Docker image*: starts that image with PostgreSQL (`docker compose`, `prod` profile), checks its health, and runs every demo scenario of [`scripts/demo.sh`](../scripts/demo.sh) through the API ([demo.md](demo.md)) |
| **Image scan** | After *Build Docker image*: scans the image with Trivy, sends the findings to the *Security* tab, and fails on a CRITICAL vulnerability that has a fix |

[Frontend CI](../.github/workflows/frontend-ci.yml), on `main` and `develop` ([frontend.md](frontend.md#tests)):

| Job | What it checks |
|---|---|
| **Frontend build and test** | The dashboard's version equals the backend's; formatting (Prettier), lint (oxlint, type-aware, folder boundaries), types (TypeScript 7); the API types regenerated from the OpenAPI snapshot equal the committed ones; unit and component tests (Vitest, MSW) with a coverage summary, failing under 80 % of lines; the production build |
| **Frontend E2E** | Starts the backend image with PostgreSQL (`docker compose`) and runs the Playwright flows in Chromium against the production build, across origins (CORS): accounts, deposit, transfer, a payment the provider approves later, roles, the session. The report and traces are kept when it fails |

[Security](../.github/workflows/security.yml), on `main` and `develop`, and every Monday:

| Job | What it checks |
|---|---|
| **CodeQL** (`java-kotlin`, `javascript-typescript`, `actions`) | Static security analysis of the Java code, the dashboard and the workflow files; findings in the *Security* tab. On a pull request, only the languages it changes; weekly and on pushes, all |
| **Dependency review** | Pull requests only: fails if the pull request adds a dependency with a known vulnerability (moderate or worse) |

[Docs check](../.github/workflows/docs.yml), on `main` and `develop`:

| Job | What it checks |
|---|---|
| **Docs links** | Every relative link and `#anchor` between the Markdown documents leads to a file and a heading that exist (lychee, offline) |

[Branch policy](../.github/workflows/branch-policy.yml), on every pull request:

| Job | What it checks |
|---|---|
| **Branch policy** | A pull request into `main` comes from `develop`, the only branch released into `main` |

**Required checks** (GitHub rulesets on `develop` and `main`): *Build and test*, *Build
Docker image*, *Migration guard*, *API contract*, *Smoke test*, *Image scan*, *Frontend
build and test*, *Frontend E2E*, and on `main` also *Branch policy*. Nothing is pushed directly to `develop` or `main`: every
change arrives through a pull request.

## Slower checks: weekly, on demand, and before a release

[Extended checks](../.github/workflows/extended-checks.yml) run every Monday, from
**Run workflow**, and on pull requests to `main`. They are not required: a red one is a
decision for a person.

| Job | What it checks |
|---|---|
| **Security scan (ZAP)** | Starts the production image and attacks the running API through its OpenAPI document, logged in; fails on a High risk alert |
| **Performance baseline (k6)** | Steady load on deposits, transfers, payments and reads; latency per operation in the run summary; fails if one gets much slower |
| **Mutation testing (PIT)** | How many deliberate bugs in the domain code the unit tests catch; reported per class |

Details and how to run each locally: [testing.md](testing.md#how-to-run-each-suite).

## Delivery: from a tag to the demo

Pushing an annotated tag `vX.Y.Z` on `main` starts [Release](../.github/workflows/release.yml).
Its jobs run one after another, each only if the previous one passed:

| Job | What it does |
|---|---|
| **Publish GitHub Release** | Checks that the tag is a version, on `main`, and matches `backend/pom.xml` and `frontend/package.json`; builds the jar; publishes the [GitHub Release](https://github.com/Kener-Cartagena/TPS/releases) with notes generated from the merged pull requests, the jar and the OpenAPI document |
| **Publish Docker image** | Builds the image and scans it with Trivy **before** publishing it; pushes it to `ghcr.io/kener-cartagena/tps-backend` as `:<version>`, `:<major>.<minor>` and `:latest`, with OCI labels (version, commit, source); attests its build provenance (a signed statement of which workflow and commit built it) |
| **Deploy** | Runs [Deploy](../.github/workflows/deploy.yml) with that version (below) |

[Deploy](../.github/workflows/deploy.yml) runs in the GitHub environment `production`:

1. checks that the image exists and can be pulled anonymously;
2. calls the platform's deploy hook with that exact image;
3. waits until the demo answers with the new version (`/actuator/info`), since the
   previous one keeps serving until the platform switches over;
4. runs the smoke test against the demo: health without details, `https` links (the
   proxy is trusted), and every demo scenario, which also creates the demo users;
5. only then, the **dashboard** of the same version: built from the release's tag with
   the demo's API address, published to Vercel (`vercel deploy --prebuilt`; Vercel's
   own Git builds are off), and checked: the page is served, and the API accepts calls
   from its origin (CORS).

Deploy also has **Run workflow** with a version: that is how a version is deployed again
or **rolled back**, without rebuilding the image (the dashboard of that version is built
again from its tag). Setting it up and operating it:
[deployment.md](deployment.md).

Check the provenance of an image (with the GitHub CLI):

```bash
gh attestation verify oci://ghcr.io/kener-cartagena/tps-backend:<version> --owner Kener-Cartagena
```

## Keeping dependencies current

[Dependabot](../.github/dependabot.yml) opens weekly pull requests into `develop` for
Maven dependencies, the dashboard's npm packages (and, apart, the API types generator's),
GitHub Actions and the Docker base images. Third-party actions are
pinned to a commit SHA, so a moved tag cannot change what runs; Dependabot updates the
SHA.
