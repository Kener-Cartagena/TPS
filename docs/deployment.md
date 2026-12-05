# Deployment

How the public demo of TPS is deployed, how to set up the same deployment from scratch,
and how to operate it: deploy, roll back, reset. Why it is built this way:
[ADR 0013](adr/0013-deployment-and-continuous-delivery.md), and for the dashboard
[ADR 0014](adr/0014-react-dashboard.md). Every variable mentioned here
is described in [configuration.md](configuration.md).

```
 git tag vX.Y.Z  →  release.yml  →  image on GHCR  →  deploy.yml  →  Render  ←→  Neon
                                                         │              ▲
                                                         │              │ API calls (CORS)
                                                         ├─ smoke test against the demo
                                                         └─ dashboard  →  Vercel
```

| Piece | Service (free plan) | What it holds |
|---|---|---|
| Image | GitHub Container Registry: `ghcr.io/kener-cartagena/tps-backend` | Every released version, public |
| Application | Render, a web service from that image, region *Virginia (US East)* | The running container and its environment variables |
| Database | Neon, project `tps-demo`, PostgreSQL 18, region *AWS US East 1* | Database `tps` |
| Dashboard | Vercel (Hobby), project `tps-dashboard` | The built dashboard, served from a CDN |
| Pipeline settings | GitHub environment `production` | Deploy hook, demo URL and users, Vercel token and ids |

## Set it up from scratch

Done once. The order matters: the Render service is created from an image, and the image
is published by the first release.

### 1. Database (Neon)

1. Create a project: PostgreSQL version **18**, region AWS US East (N. Virginia),
   database name `tps`.
2. Check in the SQL editor that the version is right (`uuidv7()` exists from 18 on):
   ```sql
   SELECT version();
   SELECT uuidv7();
   ```
   Leave the database empty: Flyway creates every table on the application's first start.
3. **Connect** → turn **Connection pooling off** (the host must not contain `-pooler`):
   Flyway and the application need a direct connection. Note the host, the user and the
   password. The JDBC URL is:
   ```
   jdbc:postgresql://<host>/tps?sslmode=require
   ```

### 2. The first release

Release as usual ([CONTRIBUTING.md](../CONTRIBUTING.md), step 6). On the very first
release the **Deploy** job of the Release run fails at its first step ("no DEMO_URL"):
there is nowhere to deploy yet. The image is published anyway.

Make the image public, so Render can pull it without credentials:
GitHub → your profile → **Packages** → `tps-backend` → **Package settings** →
**Change visibility** → **Public**.

### 3. Application (Render)

Use a Render workspace of its own: the free plan's 750 instance hours a month are per
workspace, and running out suspends every free service in it.

1. **New** → **Web Service** → **Existing image**. Image URL:
   `ghcr.io/kener-cartagena/tps-backend:<version>` (no credentials: it is public).
2. Name `tps-demo` (the URL becomes `https://tps-demo.onrender.com`, or similar),
   region **Virginia (US East)**, instance type **Free**.
3. **Environment variables**:

   | Variable | Value |
   |---|---|
   | `SPRING_DATASOURCE_URL` | `jdbc:postgresql://<neon host>/tps?sslmode=require` |
   | `SPRING_DATASOURCE_USERNAME` | the Neon user |
   | `SPRING_DATASOURCE_PASSWORD` | the Neon password |
   | `TPS_SECURITY_JWT_SECRET` | a new random key: `openssl rand -base64 32` |
   | `TPS_SECURITY_BOOTSTRAP_ADMIN_USERNAME` | `admin` |
   | `TPS_SECURITY_BOOTSTRAP_ADMIN_PASSWORD` | a strong password, kept secret |
   | `TPS_PAYMENTS_PROVIDER_API_KEY` | a new random value: `openssl rand -hex 24` |
   | `TPS_SIMULATOR_API_KEY` | the same value |
   | `SERVER_FORWARD_HEADERS_STRATEGY` | `native` |
   | `TPS_SECURITY_CORS_ORIGINS` | the dashboard's address, from step 5 (e.g. `https://tps-dashboard.vercel.app`); until then, leave it out |

   Keep the bootstrap variables: they are ignored while users exist, and they recreate
   the administrator after a [reset](#reset-the-demo).
4. **Advanced** → **Health Check Path**: `/actuator/health/readiness`. Render only
   switches traffic to a new container once this answers `UP` (application started and
   database reachable).
5. Create the service. Render pulls the image and starts it; the first start applies
   every migration on Neon. The logs are JSON lines; `Started TpsApplication` means it
   is up (about a minute and a half on the free plan).
6. **Settings** → **Deploy Hook**: copy the URL. Anyone with it can deploy: it is a
   secret.

### 4. The pipeline (GitHub)

**Settings** → **Environments** → **New environment** → `production`:

1. **Deployment branches and tags** → **Selected branches and tags** → add the branch
   rule `main` and the tag rule `v*`. A feature branch can then never deploy.
2. **Environment secrets**:

   | Secret | Value |
   |---|---|
   | `RENDER_DEPLOY_HOOK_URL` | the deploy hook of step 3.6 |
   | `DEMO_ADMIN_PASSWORD` | the administrator's password of step 3.3 |

3. **Environment variables**:

   | Variable | Value |
   |---|---|
   | `DEMO_URL` | the service's URL, e.g. `https://tps-demo.onrender.com` (no trailing `/`) |
   | `DEMO_ADMIN_USERNAME` | `admin` |
   | `DEMO_OPERATOR_PASSWORD` | the operator's password published in the README |
   | `DEMO_AUDITOR_PASSWORD` | the auditor's password published in the README |

4. Back in the failed Release run: **Re-run failed jobs**. The Deploy job now deploys
   the version, waits for it, creates the demo users (`operator.demo`, `auditor.demo`)
   and runs every demo scenario against it. From now on, every release deploys itself.

### 5. The dashboard (Vercel)

From version 1.0.0, a release also deploys the dashboard, after the API
([frontend.md](frontend.md)). Vercel's free Hobby plan is enough.

1. Sign up at <https://vercel.com> with the GitHub account (plan **Hobby**).
2. Create the project from the command line, in `frontend/` (it asks to log in the first
   time):
   ```bash
   npx vercel@68.6.0 link --project tps-dashboard
   ```
   Answer *yes* to create it. It writes `frontend/.vercel/project.json` (ignored by Git)
   with `orgId` and `projectId`. The project is not connected to the repository on
   purpose: GitHub Actions builds and publishes it (`vercel.json` also turns Git builds
   off).
3. The project's address: Vercel → the project → **Settings** → **Domains**, e.g.
   `https://tps-dashboard.vercel.app`, or with a suffix when that name is taken (the
   demo's is `https://tps-dashboard-theta.vercel.app`).
4. A token for GitHub Actions: Vercel → **Account Settings** → **Tokens** → create one
   (name `tps-github-actions`, scope: your account, with an expiration date).
5. GitHub → **Settings** → **Environments** → `production`:

   | Kind | Name | Value |
   |---|---|---|
   | Secret | `VERCEL_TOKEN` | the token of step 4 |
   | Secret | `VERCEL_ORG_ID` | `orgId` of `.vercel/project.json` |
   | Secret | `VERCEL_PROJECT_ID` | `projectId` of `.vercel/project.json` |
   | Variable | `DASHBOARD_URL` | the address of step 3 (no trailing `/`) |

6. Render → the service → **Environment** → add `TPS_SECURITY_CORS_ORIGINS` with the
   same address. Saving restarts the service. Without it the browser blocks every call
   of the dashboard, and the deploy's last check fails saying so.
7. Deploy: release a version, or **Actions** → **Deploy** → **Run workflow** with the
   current version (1.0.0 or later). The *Deploy the dashboard* job builds it from the
   version's tag, publishes it, and checks that the page is served and the API accepts
   its origin.

## Operate it

### Deploy a release

Push the tag (CONTRIBUTING.md, step 6). The Release run shows three jobs: *Publish
GitHub Release*, *Publish Docker image*, *Deploy* (two steps: *Deploy to the demo*, then
*Deploy the dashboard*). The Deploy job's summary has the
demo's link; the repository's **Deployments** page lists every deployment.

### Roll back

**Actions** → **Deploy** → **Run workflow** → branch `main`, version: the previous one
(e.g. `1.0.0`). The image is not rebuilt: the platform runs the earlier image again, and
the same checks run against it. The dashboard of that version is built again from its
tag and published (versions before 1.0.0 have none: the job says so and leaves the
current one).

Database migrations only go forward. Rolling back works while the older version still
fits the newer schema, which holds as long as migrations only add (tables, nullable
columns, constraints the old code respects). A migration that removes or renames
something must be split over two releases, so the previous release still runs on it.

### Reset the demo

Visitors' data accumulates, and a visitor can change a demo user's password (see the
[limitations](limitations-and-roadmap.md)). To start over:

1. Neon → SQL editor, database `tps`:
   ```sql
   DROP SCHEMA public CASCADE;
   CREATE SCHEMA public;
   ```
   (The tables refuse `DELETE` and `TRUNCATE` by design; dropping the schema is the way.)
2. Render → the service → **Manual Deploy** → **Restart service**: Flyway recreates the
   tables, and the bootstrap variables recreate the administrator.
3. **Actions** → **Deploy** → **Run workflow** with the current version: the demo users
   and the demo data are created again.

### Logs and health

- Render → the service → **Logs**: one JSON object per line, with `requestId` and
  `userId`. A client quoting the `X-Request-Id` of a response finds its lines.
- `GET /actuator/health` (`UP`/`DOWN`, no details) and `GET /actuator/info` (version).

### Free plan behaviour

- After 15 minutes without requests, Render stops the container; the next request
  starts it again and waits about a minute and a half. Meanwhile the payment worker and
  the daily reconciliation do not run; they catch up when it wakes.
- Neon suspends the database after a few idle minutes; the first query after that takes
  a moment longer.
- Neon's free storage is 1 GB. When it is full, writes fail and reads still work: reset
  the demo.
