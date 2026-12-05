# Configuration

Every setting TPS reads, where it comes from, and what a deployment must provide. The
defaults live in [`application.yml`](../backend/src/main/resources/application.yml),
with a comment on each; this page is the summary.

## Profiles

| Profile | When | Database | Secrets | Logs |
|---|---|---|---|---|
| `dev` (default) | Local development (`./mvnw spring-boot:run`) | The Docker PostgreSQL of `docker-compose.yml`, defaults in `application-dev.yml` | Throwaway local values, public on purpose | Plain text, with request id and user id |
| `prod` | The Docker image (locally and deployed) | **Required** environment variables, no defaults | **Required** environment variables | JSON, one object per line (Elastic Common Schema) |

The `prod` profile has no default for anything that is specific to a deployment: if a
required value is missing, the application refuses to start, instead of connecting
somewhere unexpected or running with a known key.

## Environment variables of a deployment

Spring Boot maps an environment variable to a property by its name
(`TPS_SECURITY_JWT_SECRET` → `tps.security.jwt.secret`).

| Variable | Required | Secret | Purpose |
|---|---|---|---|
| `SPRING_DATASOURCE_URL` | Yes | No | JDBC URL, e.g. `jdbc:postgresql://<host>/tps?sslmode=require` |
| `SPRING_DATASOURCE_USERNAME` | Yes | No | Database user |
| `SPRING_DATASOURCE_PASSWORD` | Yes | **Yes** | Database password |
| `TPS_SECURITY_JWT_SECRET` | Yes | **Yes** | Key that signs the access tokens: Base64, at least 32 bytes (`openssl rand -base64 32`). Whoever has it can issue tokens for anyone |
| `TPS_SECURITY_BOOTSTRAP_ADMIN_USERNAME` | First start | No | Creates the first administrator, only while the database has no users |
| `TPS_SECURITY_BOOTSTRAP_ADMIN_PASSWORD` | First start | **Yes** | Its password (at least 12 characters) |
| `TPS_PAYMENTS_PROVIDER_API_KEY` | Yes | **Yes** | The key TPS presents to the payment provider, for payments and statements |
| `TPS_SIMULATOR_API_KEY` | Yes | **Yes** | The key the simulated provider expects: the same value as above |
| `TPS_SECURITY_CORS_ORIGINS` | With the dashboard | No | Origins whose pages may call the API from a browser, e.g. `https://tps-dashboard.vercel.app` (comma-separated; [security.md](security.md#browsers-and-cors)) |
| `SERVER_FORWARD_HEADERS_STRATEGY` | Behind a proxy | No | `native` to trust `X-Forwarded-*` from the proxy ([below](#behind-a-reverse-proxy)) |
| `PORT` | No | No | The port to listen on (default `8080`); hosting platforms set it |
| `SPRING_PROFILES_ACTIVE` | No | No | `prod`, already set by the image |

`.env.example` lists the variables `docker-compose.yml` uses locally, with throwaway
values.

### Where each one lives

| Where | What | Who reads it |
|---|---|---|
| `.env` (local, git-ignored) | Local values for `docker compose` | Docker Compose |
| Render → the web service → Environment | Every variable of the table above | The running application |
| GitHub → Settings → Environments → `production` | The deploy hook and the demo's administrator password (secrets), the demo's URL and users (variables) | `deploy.yml` ([deployment.md](deployment.md)) |

No secret is ever committed: the repository only contains the throwaway local values of
`application-dev.yml` and `docker-compose.yml`, which are documented as such.

## Behind a reverse proxy

A hosting platform puts a proxy in front of the application: it terminates HTTPS and
forwards each request over plain HTTP, adding `X-Forwarded-For` (the client's address)
and `X-Forwarded-Proto` (`https`). Without trusting those headers, TPS believes every
request comes from the proxy, over http:

- the login rate limit counts all clients together, as one address;
- the links TPS builds (`Location` headers, the server of Swagger UI) start with `http://`,
  and Swagger UI's "Try it out" fails from an `https` page.

`SERVER_FORWARD_HEADERS_STRATEGY=native` makes Tomcat use those headers, **only** for
requests arriving from a trusted proxy: by default private and loopback addresses
(`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `127.0.0.0/8`, ...), where a platform's
proxy connects from. A proxy elsewhere is configured with
`SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` (a regular expression of its addresses).

It stays off by default (`none`): an application reached directly must not let a client
choose its own address with a header. Tests: `ForwardedHeadersTests` (with a trusted
proxy) and `EndpointExposureTests` (headers from a client are ignored by default). The
post-deploy check verifies it on the demo: Swagger UI's server must be `https`.

## JVM and container

The image sets its JVM options for a small container (512 MB, a tenth of a CPU) in
`JAVA_TOOL_OPTIONS`: Serial GC, the C1 compiler only, a fixed 300 MB heap, and an AOT
cache created while the image is built. They are part of the image, not of the
deployment: the AOT cache only works with the memory settings it was created with, so
change them in [`backend/Dockerfile`](../backend/Dockerfile) and rebuild. Measurements:
[ADR 0013](adr/0013-deployment-and-continuous-delivery.md).

## Everything else

The settings with a sensible default, which a deployment normally does not touch:

| Area | Settings |
|---|---|
| Security: token lifetime, lockout, login rate limit, request body limit | [security.md](security.md#configuration) |
| Transactions: lock timeout | `tps.transactions.lock-timeout` (`5s`), [transactions.md](transactions.md#concurrency) |
| Payments: provider URL, timeouts, retries, worker | [payments.md](payments.md#configuration) |
| Reconciliation: statement URL, timeouts, daily schedule | [reconciliation.md](reconciliation.md#configuration) |
| Database pool and timeouts | `spring.datasource.hikari.*` in `application.yml`: 10 connections, 5 s to get one, then `503` |
| Operations: exposed actuator endpoints | `health` and `info` only, without details in `prod` |
