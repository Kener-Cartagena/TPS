# Contributing

This document describes the day-to-day workflow for the TPS repository. The
reasoning behind it is recorded in
[ADR 0003](docs/adr/0003-branching-and-commit-conventions.md).

## Workflow

1. Start from an up-to-date `develop`:
   ```bash
   git switch develop
   git pull
   git switch -c feature/<short-description>
   ```
2. Make small, focused commits using [Conventional Commits](https://www.conventionalcommits.org/).
3. Run the build locally before pushing, for the side you changed:
   ```bash
   cd backend && ./mvnw verify
   cd frontend && npm run check      # format, lint, types, tests with coverage
   ```
   The dashboard's end-to-end tests need the backend running:
   [docs/frontend.md](docs/frontend.md#tests).
   After an API change, regenerate the dashboard's API types too
   (`npm run api:types` in `frontend/`).
   If you changed the REST API on purpose (an endpoint, a field, an error code),
   update its reviewed snapshot and commit it with the change:
   ```bash
   UPDATE=true bash .github/scripts/check-api-contract.sh   # from the repository root
   ```
   Without the flag, the script only compares, like the *API contract* CI job.
4. Push the branch and open a pull request into `develop`. GitHub proposes
   `main` as the base: change it to `develop` before creating the pull request
   (or later with **Edit** next to its title). Fill in the PR template.
5. Merge once the checks are green. Required: *Build and test*, *Build
   Docker image*, *Migration guard*, *API contract*, *Smoke test* and *Image
   scan* (**Backend CI**), *Frontend build and test* and *Frontend E2E*
   (**Frontend CI**), and on
   `main` also *Branch policy* (**Branch policy**: only `develop` can be merged
   into `main`). Also review the **Security** workflow (*CodeQL* and
   *Dependency review*). On a pull request into `main` (a release), also read the
   **Extended checks** before merging: *Security scan (ZAP)*, *Performance
   baseline (k6)* and *Mutation testing (PIT)*. They are not required (they also
   run on a schedule, with no pull request to block), so a red one is a decision
   for a person: fix it first, or explain in the pull request why it can wait.
   The **Docs check** workflow (*Docs links*) checks the links and anchors between
   the documents; it is not required, but a broken link is fixed before merging.
   A pull request only runs the checks of what it changes (a dashboard change skips
   the backend's, a docs change runs only the docs check); a skipped required check
   counts as passed. See [docs/ci-cd.md](docs/ci-cd.md#what-runs-for-each-change).
6. When a phase is complete, release it:
   1. On a `release/vX.Y.Z` branch from `develop`, set the version in
      `backend/pom.xml` and `frontend/package.json` to `X.Y.Z` (without
      `-SNAPSHOT`; `npm version X.Y.Z --no-git-tag-version` in `frontend/` updates
      its lock file too) and merge it into `develop` through a pull request.
   2. Open a pull request from `develop` into `main` and merge it.
   3. Tag the merge commit on `main` with an annotated tag and push it:
      ```bash
      git switch main && git pull
      git tag -a vX.Y.Z -m "Release vX.Y.Z"
      git push origin vX.Y.Z
      ```
      The tag starts the **Release** workflow: it checks that the tag is on `main`
      and matches the version in `backend/pom.xml` and `frontend/package.json`,
      builds the jar, and publishes
      the GitHub Release with notes generated from the merged pull requests, the
      jar and the OpenAPI document. It then publishes the Docker image
      `ghcr.io/kener-cartagena/tps-backend:X.Y.Z` (scanned, with a provenance
      attestation) and deploys it to the public demo through the **Deploy**
      workflow, which waits for the new version and runs the demo scenarios
      against it, and then the dashboard to Vercel. For a tag pushed earlier, run it by hand: **Actions → Release →
      Run workflow**, with the tag (a manual run publishes but does not deploy).
      To deploy or roll back to any published version: **Actions → Deploy → Run
      workflow**. The demo itself is set up once, by hand:
      [docs/deployment.md](docs/deployment.md).
   4. The next phase starts by bumping `develop` to the next
      `-SNAPSHOT` version (e.g. `1.1.0-SNAPSHOT`) in both files, in its first commit.

## Branch names

`feature/*`, `fix/*`, `test/*`, `docs/*`, `ci/*` — lowercase, words separated
by hyphens, e.g. `feature/phase-3-accounts-ledger`.

## Commit messages

```
<type>(<optional scope>): <imperative summary, max ~72 chars>
```

| Type | Use for |
|---|---|
| `feat` | New functionality |
| `fix` | Bug fixes |
| `test` | Adding or changing tests only |
| `docs` | Documentation only |
| `refactor` | Code changes that neither fix a bug nor add a feature |
| `build` | Build system or dependencies (Maven, Docker) |
| `ci` | GitHub Actions workflows |
| `chore` | Maintenance that fits nowhere else |

## Code conventions

- Code is organized by business module — see
  [ADR 0001](docs/adr/0001-modular-monolith.md).
- REST endpoints follow [docs/api-conventions.md](docs/api-conventions.md):
  modules throw the exception categories of `shared.error` (not found, conflict,
  business rule violation, ...) with their own `ErrorCode` and never build error
  responses themselves — see
  [ADR 0004](docs/adr/0004-api-conventions-and-error-format.md).
- Every protected operation checks a permission from `identity.Permissions`
  with `@PreAuthorize`, never a role, and is added to `AuthorizationMatrixTests`
  — see [docs/security.md](docs/security.md).
- Code that needs the current time injects `java.time.Clock` instead of calling
  `Instant.now()`, so it can be tested with a fixed clock.
- An operation worth auditing outside the books (security, administration,
  reconciliation) publishes a `shared.audit.AuditEvent` with an `AuditAction` of
  its module; money movements already keep their own history — see
  [ADR 0011](docs/adr/0011-audit-trail-and-operational-logs.md).
- Log lines that operations may alert on use SLF4J key-value pairs with a stable
  `event` name (e.g. `payment.retries_exhausted`); never log secrets or personal
  documents.
- Tests follow [docs/testing.md](docs/testing.md): a rule that must hold for every
  input gets a property-based test (jqwik, classes named `*PropertyTests`); an
  integration test uses exactly the shared annotations
  (`@SpringBootTest(webEnvironment = RANDOM_PORT)`, `@AutoConfigureRestTestClient`,
  `@Import(TestcontainersConfiguration.class)`), so it reuses the one Spring context
  and database instead of starting new ones; a new public endpoint is added on purpose
  to the list in `EndpointExposureTests`.
- Schema changes are new Flyway migrations; merged migrations are never edited
  — see [ADR 0002](docs/adr/0002-postgresql-and-flyway.md). The *Migration
  guard* check enforces it: it fails if a merged migration is modified, deleted
  or renamed, or if a new one is misnamed or older than the latest merged one.
  Check locally with
  `EVENT_NAME=pull_request BASE_REF=develop .github/scripts/check-migrations.sh`
  (after committing).
- Money is `shared.money.Money`, never `double`; amounts are moved only through
  ledger journal entries — see [docs/ledger.md](docs/ledger.md).
- Formatting follows [.editorconfig](.editorconfig) (4 spaces, LF line endings; 2
  spaces in `frontend/`, where Prettier formats).
- Dashboard code follows [docs/frontend.md](docs/frontend.md#how-the-code-is-organised):
  one folder per feature, used by others only through its `index.ts`; every API call
  through a TanStack Query hook of the feature's `api.ts`; every page tested through
  the router, with the API answered by MSW — see
  [ADR 0014](docs/adr/0014-react-dashboard.md).
- Never commit secrets or `.env` files. Use `.env.example` for documented
  placeholders. GitHub's secret scanning with push protection is enabled for the
  repository (**Settings → Code security**): a push that contains a known kind of
  secret (a token, a private key) is refused before it reaches GitHub.
