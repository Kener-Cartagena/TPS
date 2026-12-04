# ADR 0013 — Deployment and continuous delivery

- **Status:** Accepted
- **Date:** 2026-12-04

## Context

Until Phase 9, TPS could be built, tested and run locally, and every release produced a
GitHub Release with a jar. Nobody could try it without cloning the repository, installing
Docker and starting it. Phase 9 makes it publicly accessible: a demo a recruiter can open
in a browser, a Docker image anyone can run, and a pipeline that takes a tagged release
to that demo without manual steps.

The constraints:

- **Free.** The project must cost nothing to run. Free hosting plans are small: the one
  chosen gives a container 512 MB of memory and a tenth of a CPU, and stops it after 15
  minutes without traffic.
- **PostgreSQL 18.** Migration V10 uses `uuidv7()`, which only exists from PostgreSQL 18.
- **Public and financial-looking.** An API that moves (simulated) money is open on the
  internet: it must not be possible to take over the demo, and any visitor must be able
  to use it.
- **Learning.** The pipeline is also how the author learns continuous delivery: each
  concept (registry, environments, reusable workflows, attestations, rollback) should be
  visible and explained.

## Decision

1. **Hosting: Render (application) + Neon (database).** The application runs on a Render
   free web service, from the published Docker image (not built by Render). The database
   is a Neon free PostgreSQL 18 project, in the same region (US East). Render's free plan
   sleeps after 15 minutes idle and wakes on the next request; that is accepted for a
   demo. A virtual machine (e.g. an always-free cloud VM with Docker Compose) was the
   alternative: always on, but an operating system, TLS and backups to look after.
   Neon is reached through its direct endpoint, not its pooler (transaction-mode pooling
   breaks Flyway's and the application's session-level features).

2. **Continuous delivery on tags.** A release is the annotated tag `vX.Y.Z` on `main`
   (unchanged since ADR 0003). Pushing it runs `release.yml`: the GitHub Release (as
   before), then the production image is built, **scanned before it is published**
   (Trivy, the same gate as the Image scan check), pushed to GitHub Container Registry as
   `ghcr.io/<owner>/tps-backend:<version>` (plus `:<major>.<minor>` and `:latest`), given
   a signed **build provenance attestation**, and deployed. Merges to `develop` or `main`
   never deploy by themselves: a person decides when, by tagging (delivery, not
   deployment).

3. **Deployment is its own reusable workflow.** `deploy.yml` deploys a version that is
   already published. `release.yml` calls it; it also has a "Run workflow" button, which
   is how a version is deployed again or **rolled back**: a rollback is a deploy of an
   earlier image, nothing is rebuilt. It runs in the GitHub environment `production`,
   which holds the platform's deploy hook and the demo's administrator password as
   secrets, records each deployment, and only accepts `main` and version tags. It asks
   Render to deploy the exact image through the deploy hook, waits until the demo reports
   that version, and runs the smoke test against it. Render itself only switches traffic
   to the new container once its health check (readiness) passes, so a version that does
   not start never replaces the running one.

4. **One check for CI and for deployments.** The smoke test (CI, against the image just
   built) and the post-deploy check (against the demo) are the same script: health,
   version, https links, and every demo scenario of `scripts/demo.sh` through the API.
   The demo scenarios are also the documentation of what TPS does (`docs/demo.md`), so
   they cannot drift from what actually works.

5. **The demo: published users, no demo code.** The demo has two users whose credentials
   are published in the README: an operator (moves money) and an auditor (reads the
   ledger and the audit trail). The administrator's password is a secret, so nobody else
   can create users or change roles. The demo users and the demo data are created
   **through the public API** by the post-deploy check, with the same code paths as any
   client; the application has no demo mode. Visitors' data accumulates; a reset is
   manual (docs/deployment.md). Swagger UI stays public (ADR 0004).

6. **Trusting the platform's proxy, and only it.** Behind Render's proxy every request
   seems to come from the proxy, over http. The application now honours `X-Forwarded-For`
   and `X-Forwarded-Proto` when `SERVER_FORWARD_HEADERS_STRATEGY=native` is set, and then
   only from trusted (private network) addresses: the login rate limit counts each
   client, and the links TPS builds (`Location`, Swagger UI's server) use `https`. The
   default stays off, so a client connecting directly cannot choose its own address.

7. **An image tuned for a tenth of a CPU.** Measured with Docker limited to 0.1 CPU and
   512 MB, the image took **283 s** to start. It now starts in **82 s**:
   - the JIT stops at C1 (`-XX:TieredStopAtLevel=1`): the optimizing compiler competed
     with startup for the CPU (283 s → 132 s);
   - an **AOT cache** (Java 25, JEP 483/514/515) is created while the image is built, by a
     training run that starts the Spring context without a database
     (`spring.context.exit=onRefresh`): classes are loaded and linked from the cache
     (132 s → 82 s);
   - Serial GC and a fixed heap (`-Xms64m -Xmx300m`): the AOT cache only works with the
     memory settings it was created with, so they are fixed in the image (a heap above
     4 GB, for example, makes the JVM refuse to start with that cache);
   - the jar is split into layers (libraries first), so a new version only ships the
     layers that changed.
   Memory in use after the full demo: about 270 MB of 512 MB.

8. **Documentation for evaluating the project.** Diagrams are Mermaid inside the
   Markdown documents (rendered by GitHub, versioned with the code, only what is
   implemented): architecture and modules, the database, and one sequence diagram per
   financial operation. The OpenAPI document documents the real success status of each
   operation (201, 202, 204) and its errors as Problem Details. A new **Docs check**
   workflow checks every link and anchor between the documents.

## Consequences

- Anyone can try TPS without installing anything (the demo), or run a released version
  with only Docker (`TPS_BACKEND_IMAGE=ghcr.io/...`, then `docker compose --profile app
  pull backend` and `up --no-build`), and verify where the image comes from
  (`gh attestation verify`).
- Releasing stays one action, pushing a tag; deploying, checking and recording the
  deployment follow from it. Rolling back is one form with a version number.
- The demo sleeps: the first request after 15 idle minutes waits about a minute and a
  half. While it sleeps, the payment retry worker and the daily reconciliation do not
  run; they catch up when it wakes (retries are due by time, and a day can be reconciled
  by `POST /reconciliation/runs`).
- Free plans have quotas (Render: 750 instance hours a month per workspace; Neon: 1 GB of
  storage). The demo uses its own Render workspace, so it cannot exhaust another
  project's hours. When Neon's storage fills up, writes fail; reads keep working.
- The published demo users can be misused by visitors: locking one with failed logins
  (it unlocks by itself after 15 minutes), or changing its password (any user can change
  their own). TPS has no administrative password reset yet, so the second needs a reset
  of the demo database; both are listed as limitations.
- The JVM options of the image are part of its build: changing the heap means editing
  the Dockerfile and rebuilding, not setting `JAVA_TOOL_OPTIONS` at deployment.
- Render does not run the image's `HEALTHCHECK` (there is none); its own health check
  path is configured on the service: `/actuator/health/readiness`.
