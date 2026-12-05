# Security model

How users authenticate to TPS and what each of them may do. The reasoning
behind these choices is in
[ADR 0005](adr/0005-authentication-and-authorization.md).

## Users and roles

Users are the people who operate TPS (back-office staff), not customers. Each
user has exactly one role:

| Role | Purpose |
|---|---|
| `SYSTEM_ADMIN` | Manages users and their access. Does **not** execute financial operations. |
| `OPERATOR` | Executes day-to-day financial operations. |
| `AUDITOR` | Read-only access for audit and compliance, including who has access. |

Users are never deleted, only disabled, so every recorded action keeps pointing
to a real user.

## Permissions

Endpoints check **permissions**, not roles. Each role grants a fixed set of
permissions, defined in
[`Role.java`](../backend/src/main/java/io/github/kenercartagena/tps/identity/domain/Role.java)
and pinned by
[`AuthorizationMatrixTests`](../backend/src/test/java/io/github/kenercartagena/tps/identity/web/AuthorizationMatrixTests.java).

A permission is added in the phase that introduces the operation it protects:

| Permission | SYSTEM_ADMIN | OPERATOR | AUDITOR | Phase |
|---|:-:|:-:|:-:|---|
| `USER_READ` | ✔ | | ✔ | 2 ✅ |
| `USER_MANAGE` | ✔ | | | 2 ✅ |
| `ACCOUNT_READ` | | ✔ | ✔ | 3 ✅ |
| `ACCOUNT_MANAGE` | | ✔ | | 3 ✅ |
| `LEDGER_READ` | | | ✔ | 3 ✅ |
| `TRANSACTION_READ` | | ✔ | ✔ | 4 ✅ |
| `DEPOSIT_EXECUTE` | | ✔ | | 4 ✅ |
| `WITHDRAWAL_EXECUTE` | | ✔ | | 4 ✅ |
| `TRANSFER_EXECUTE` | | ✔ | | 5 ✅ |
| `REVERSAL_EXECUTE` | | ✔ | | 5 ✅ |
| `PAYMENT_EXECUTE` | | ✔ | | 6 ✅ |
| `RECONCILIATION_RUN` | | ✔ | | 7 ✅ |
| `RECONCILIATION_READ` | | ✔ | ✔ | 7 ✅ |
| `AUDIT_READ` | | | ✔ | 7 ✅ |

`LEDGER_READ` (internal accounts, journal entries, ledger verification) is for
auditors only: operators work with customer accounts, and their balances and
movements, through `ACCOUNT_READ`.

`AUDIT_READ` is for auditors only too: the audit trail records what administrators
and operators do, so neither of them reads it. `RECONCILIATION_RUN` counts as moving
money (it settles pending payments and can release their money), so administrators
and auditors never have it.

Rules enforced for every caller:

- Administrators cannot change their own role or status (`SELF_MODIFICATION_NOT_ALLOWED`).
- At least one active `SYSTEM_ADMIN` always remains (`LAST_ACTIVE_ADMIN`).

## Endpoints

| Method and path | Access | Description |
|---|---|---|
| `POST /api/v1/auth/tokens` | public | Log in; returns an access token |
| `GET /api/v1/users/me` | authenticated | My profile |
| `PUT /api/v1/users/me/password` | authenticated | Change my password (requires the current one) |
| `POST /api/v1/users` | `USER_MANAGE` | Create a user |
| `GET /api/v1/users` | `USER_READ` | List users (paginated, sorted by username) |
| `GET /api/v1/users/{userId}` | `USER_READ` | Get a user |
| `PUT /api/v1/users/{userId}/role` | `USER_MANAGE` | Change a user's role |
| `PUT /api/v1/users/{userId}/status` | `USER_MANAGE` | Activate (also unlocks) or disable a user |

Account holders, accounts and the ledger (`ACCOUNT_READ`, `ACCOUNT_MANAGE`,
`LEDGER_READ`): see the endpoint table in [ledger.md](ledger.md#endpoints).
Deposits, withdrawals, transfers, reversals and transactions (`DEPOSIT_EXECUTE`,
`WITHDRAWAL_EXECUTE`, `TRANSFER_EXECUTE`, `REVERSAL_EXECUTE`, `TRANSACTION_READ`):
see [transactions.md](transactions.md#endpoints). Payments (`PAYMENT_EXECUTE`,
`TRANSACTION_READ`): see [payments.md](payments.md#endpoints). Reconciliation
(`RECONCILIATION_RUN`, `RECONCILIATION_READ`): see
[reconciliation.md](reconciliation.md#endpoints).

| Method and path | Access | Description |
|---|---|---|
| `GET /api/v1/audit-events?actorId=&action=&resourceType=&resourceId=&from=&to=` | `AUDIT_READ` | The audit trail, newest first |

The simulated payment provider (`/simulator/v1/**`) is not part of the TPS API: it has
its own filter chain and accepts only its API key (`X-Api-Key`), never a user's token
(see [payments.md](payments.md#the-simulated-provider)).

Also public: `/actuator/health/**`, `/actuator/info`, `/v3/api-docs`,
`/swagger-ui.html`. Everything else requires a token; unknown URLs answer `401`
to anonymous callers.

## Authentication

1. Log in:
   ```bash
   curl -X POST http://localhost:8080/api/v1/auth/tokens \
     -H "Content-Type: application/json" \
     -d '{"username": "admin", "password": "admin-local-password"}'
   ```
   ```json
   {
     "accessToken": "eyJhbGciOi...",
     "tokenType": "Bearer",
     "expiresIn": 1800,
     "expiresAt": "2026-11-24T10:30:00Z"
   }
   ```
2. Send the token with every request:
   ```bash
   curl http://localhost:8080/api/v1/users/me -H "Authorization: Bearer eyJhbGciOi..."
   ```
3. In Swagger UI (`/swagger-ui.html`): run the login operation, copy
   `accessToken`, click **Authorize** and paste it.

The token is a JWT signed with HMAC-SHA256. Its claims are `sub` (the user id),
`username`, `role`, `iss`, `iat`, `exp` and `jti`. It is valid for 30 minutes.

### Local credentials

With the `dev` profile (and `docker compose --profile app up`), the first start
against an empty database creates the administrator **`admin`** /
**`admin-local-password`**. These values and the local JWT secret are public in
the repository: they are only for your machine.

## Passwords and login protection

- Hashed with bcrypt through Spring Security's `DelegatingPasswordEncoder`; the
  hash is stored with its algorithm id (`{bcrypt}...`). Passwords are never logged
  or returned.
- Policy (NIST SP 800-63B): 12 to 64 characters, any characters including spaces,
  no composition rules, at most 72 bytes, not equal to the username.
- After **5** consecutive failed logins the account is locked for **15 minutes**.
  An administrator can unlock it earlier by setting its status to `ACTIVE`.
- Every login failure returns the same response (`401 INVALID_CREDENTIALS`,
  "Invalid username or password."), whatever the reason.
- **Per address:** at most **20** login attempts per minute from one client address,
  successful or not, whatever the username. The lockout protects one account from
  many guesses; this limit protects all accounts from one client trying passwords
  across many usernames (password spraying). Over the limit: `429 RATE_LIMITED` with a
  `Retry-After` header (seconds), and the attempt is not checked at all. Each refusal
  is logged with the event name `login.rate_limited`. Implemented with Bucket4j
  (token bucket) in memory, so the count is per instance and starts over on restart.

## Hardening against hostile input

Checked by `HostileInputTests` and `EndpointExposureTests` (see
[testing.md](testing.md#security-tests)):

- **Strict JSON.** A request body with a field TPS does not know is refused
  (`400 VALIDATION_FAILED`, "is not a known field"), so a client cannot set what TPS
  decides (a balance, a status, an id) and a typo in a field name is not silently
  ignored. Responses stay lenient for clients: TPS may add fields.
- **Text TPS cannot store is refused at the door:** the NUL character, in a JSON body
  (`400 VALIDATION_FAILED` naming the field) or in a query parameter (`400 BAD_REQUEST`);
  other control characters in query parameters too. PostgreSQL cannot store NUL in text,
  so before this check such a value reached the database and failed there with a `500`.
  A query string that cannot be parsed (a parameter without a name, `?=`) is a
  `400 BAD_REQUEST` as well; the ZAP scan found it was a `500`.
- **Request bodies of at most 64 KB** (`413 PAYLOAD_TOO_LARGE`), checked before the body is
  read, chunked bodies included. Every legitimate request of the API is well under 1 KB.
- **Errors reveal nothing about the inside:** no stack traces, SQL, class or library
  names in any response; a database that cannot be reached answers
  `503 SERVICE_UNAVAILABLE` with `Retry-After`, not a `500` with its message.
- **No endpoint is public by accident.** A test enumerates every operation Spring MVC
  serves and calls it without credentials: anything not on its short public list must
  answer `401`. Unsigned tokens (`alg: none`) are refused like any invalid token.
- **Only the `health` and `info` actuator endpoints are exposed**, and in production
  health shows only `UP` or `DOWN` (checked by the smoke test on the production image).
- **Security headers on every response:** Spring Security's defaults
  (`X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Cache-Control: no-store`,
  HSTS over HTTPS) and `Cross-Origin-Resource-Policy: same-origin`, so other sites cannot
  embed TPS responses (added after the first ZAP scan; CORS calls are not affected).

Scanned in CI: the source code (CodeQL), new dependencies (dependency review), the
production image (Trivy, on every push), and the running API (OWASP ZAP, weekly and on
release pull requests). See [testing.md](testing.md#security-scans).

## Browsers and CORS

The dashboard ([frontend.md](frontend.md)) is served from another origin than the API,
so a browser only lets it read TPS's answers if TPS allows that origin (CORS). The
allowed origins are configured, never guessed
([`DashboardCors`](../backend/src/main/java/io/github/kenercartagena/tps/identity/security/DashboardCors.java),
pinned by `CorsTests`):

- **None by default.** Without `TPS_SECURITY_CORS_ORIGINS`, no CORS header is ever sent.
  The demo allows exactly the dashboard's address.
- **Exact origins only**: `https://host[:port]`, no path, no wildcard. Anything else stops
  the application at startup.
- **Only what the dashboard uses**: `/api/**`, health and info. Never the simulator or the
  API documentation.
- **Methods `GET`, `POST`, `PUT`**, and only the request headers `Authorization`,
  `Content-Type` and `Idempotency-Key`. The headers the dashboard reads are exposed:
  `Location`, `Retry-After`, `Idempotent-Replayed`, `X-Request-Id`.
- **No credentials (cookies).** The dashboard sends its token in the `Authorization`
  header itself, so CSRF stays out of scope ([ADR 0014](adr/0014-react-dashboard.md)).
- A browser request from any other origin is refused with `403`. Requests without an
  `Origin` header (curl, scripts, servers) are not affected: CORS protects browser users,
  it does not authenticate anyone.

## Audit trail

Who did what, and when, outside the books, in an append-only table that nobody can
edit, administrators included (see
[ADR 0011](adr/0011-audit-trail-and-operational-logs.md)). Each event has `occurredAt`,
`action`, `resourceType` and `resourceId`, `actorId` (none for TPS itself or an anonymous
caller), the `requestId` of the request (to find its log lines) and a few `details`.

| Action | Resource | Details |
|---|---|---|
| `LOGIN_SUCCEEDED` | `USER` | |
| `LOGIN_FAILED` | `USER` (none for an unknown username) | `reason`: `BAD_CREDENTIALS`, `LOCKED`, `DISABLED` |
| `USER_LOCKED` | `USER` | `lockedUntil`, `failedLogins` |
| `ACCESS_DENIED` | `REQUEST` | `method`, `path`, `rule` (the permission check that refused it) |
| `USER_CREATED` | `USER` | `username`, `role` |
| `USER_ROLE_CHANGED` / `USER_STATUS_CHANGED` | `USER` | `from`, `to` |
| `PASSWORD_CHANGED` | `USER` | |
| `ACCOUNT_HOLDER_REGISTERED` | `ACCOUNT_HOLDER` | `holderType` |
| `ACCOUNT_OPENED` | `ACCOUNT` | `accountNumber`, `holderId`, `type`, `currency` |
| `ACCOUNT_STATUS_CHANGED` | `ACCOUNT` | `from`, `to`, `reason` |
| `RECONCILIATION_RUN_COMPLETED` / `RECONCILIATION_RUN_FAILED` | `RECONCILIATION_RUN` | `businessDate`, counts or `reason` |
| `RECONCILIATION_ITEM_RESOLVED` | `RECONCILIATION_ITEM` | `resolution`, `outcome`, `reference`, `runId` |

An event is stored in the same database transaction as what it records: a refused
operation leaves none. Money movements are not repeated here: each transaction keeps who
requested it and its status history, and the ledger its journal entries. Passwords,
tokens, keys and the username typed in a failed login of an unknown user are never
stored. Anonymous `401`s are not recorded.

```bash
curl "http://localhost:8080/api/v1/audit-events?action=ACCESS_DENIED&from=2026-11-30T00:00:00Z"   -H "Authorization: Bearer <auditor token>"
```

Every log line of a request also carries its `requestId` and, once the token is verified,
the `userId` (fields of the JSON logs in the `prod` profile).

## Error responses

Security errors use the standard [Problem Details format](api-conventions.md#errors-rfc-9457-problem-details):

| Status | `code` | When |
|---|---|---|
| `401` | `INVALID_CREDENTIALS` | Login failed |
| `401` | `AUTHENTICATION_REQUIRED` | No token, or the token is malformed, tampered with, expired or from another issuer |
| `403` | `ACCESS_DENIED` | Valid token, but the role lacks the permission |
| `429` | `RATE_LIMITED` | Too many login attempts from one address; retry after `Retry-After` seconds |

A `401` carries the RFC 6750 header `WWW-Authenticate: Bearer`, or
`Bearer error="invalid_token"` when a token was sent but rejected.

## Configuration

| Property | Environment variable | Default |
|---|---|---|
| `tps.security.jwt.secret` | `TPS_SECURITY_JWT_SECRET` | none: **required**, Base64, at least 32 bytes |
| `tps.security.jwt.issuer` | `TPS_SECURITY_JWT_ISSUER` | `tps` |
| `tps.security.jwt.expiration` | `TPS_SECURITY_JWT_EXPIRATION` | `30m` |
| `tps.security.login.max-attempts` | `TPS_SECURITY_LOGIN_MAXATTEMPTS` | `5` |
| `tps.security.login.lockout` | `TPS_SECURITY_LOGIN_LOCKOUT` | `15m` |
| `tps.security.login.rate-limit.attempts` | `TPS_SECURITY_LOGIN_RATELIMIT_ATTEMPTS` | `20` |
| `tps.security.login.rate-limit.period` | `TPS_SECURITY_LOGIN_RATELIMIT_PERIOD` | `1m` |
| `tps.api.max-request-body` | `TPS_API_MAXREQUESTBODY` | `64KB` |
| `tps.security.cors.origins` | `TPS_SECURITY_CORS_ORIGINS` | none: no browser origin may call the API ([above](#browsers-and-cors)) |
| `server.forward-headers-strategy` | `SERVER_FORWARD_HEADERS_STRATEGY` | `none`; `native` behind a trusted proxy ([configuration.md](configuration.md#behind-a-reverse-proxy)) |
| `tps.security.bootstrap.admin.username` | `TPS_SECURITY_BOOTSTRAP_ADMIN_USERNAME` | none |
| `tps.security.bootstrap.admin.password` | `TPS_SECURITY_BOOTSTRAP_ADMIN_PASSWORD` | none |

Generate a secret with `openssl rand -base64 32`. The bootstrap administrator is
only created when the database has no users at all; afterwards the variables are
ignored and can be removed.

## Known limitations

These are deliberate trade-offs for v1, recorded so they are not mistaken for
oversights:

- **Tokens cannot be revoked.** A disabled user, or one whose role changed, keeps
  their current access until the token expires (at most 30 minutes).
- **No refresh tokens.** Users log in again when the token expires; the dashboard warns
  before it does. The design for later (an `HttpOnly` cookie, rotated on every use) is
  recorded in [ADR 0014](adr/0014-react-dashboard.md).
- **The login rate limit is per instance, in memory.** Several instances would need a
  shared store. Behind a reverse proxy it counts each client only when the proxy is
  trusted (`SERVER_FORWARD_HEADERS_STRATEGY=native`, [configuration.md](configuration.md#behind-a-reverse-proxy));
  otherwise every client shares the proxy's address.
- **Only login is rate limited.** Other operations need a valid token, and are limited
  by the lockout and the token's lifetime, not by a request rate.
- **The audit trail is never archived.** It grows without limit; moving old events
  to cheaper storage is future work.
- **No password reset by an administrator.** A user who forgets their password
  needs a new account for now.
