# ADR 0012 — Testing strategy, quality gates and hardening

- **Status:** Accepted
- **Date:** 2026-12-03

## Context

Every phase so far added its own tests: unit tests of the domain, integration tests
against a real PostgreSQL (Testcontainers), concurrency tests, database constraint tests
and an authorization matrix per module. They prove the cases someone thought of. Phase 8
asks what they do not: cases nobody wrote down, failures in the middle of an operation,
an unreachable database, hostile clients, the production image itself, and how fast it
answers. It also asks how to keep that level once reached, without making every push
slow.

Four defects found while answering those questions shaped the decisions below:

- Text with a NUL character (`\u0000`), in a JSON body or a query parameter, reached
  PostgreSQL, which cannot store it, and failed there with a `500`.
- The database connection had no timeouts: with the database unreachable, a request
  waited for the operating system to give up, minutes later.
- Nothing limited how many logins one client address could attempt; only each account
  was locked after 5 failures, which does not stop one client trying one password on
  many usernames.
- The first OWASP ZAP scan found that a query string with a parameter without a name
  (`?=`) was a `500`: Tomcat refuses to parse it while Spring MVC binds the parameters.

## Decision

1. **Tests that search instead of enumerate.**
   - **Property-based tests (jqwik)** for the domain rules that hold for *every* input:
     money arithmetic, the transaction status machine, request fingerprints, and the
     ledger, where hundreds of random sequences of journal entries (some deliberately
     unbalanced) are checked against an independent model of what must be accepted.
     A failure is shrunk to the smallest example and its seed is printed, so it can be
     replayed.
   - **A model-based test against the running application**: a random sequence of
     deposits, withdrawals, transfers, reversals and payments through the real API,
     where a model in the test predicts each outcome (completed, insufficient funds,
     declined, not reversible...) and every balance; the books are verified at the
     end. The seed is printed and can be fixed with `-Dtps.test.seed`.
2. **Failure injection.** Mockito spies on the real beans make an operation fail *after*
   its journal entry was posted, or after the provider approved a payment, and the
   tests check that nothing partial is left and that the retry completes it exactly
   once. Pausing the database container checks that requests fail fast with `503` while
   it is unreachable and succeed again, with the same idempotency key, when it is back.
3. **Hardening of the API.**
   - Connection timeouts (Hikari: 5 s to get a connection; driver: 5 s to connect,
     30 s of silence on a socket) and `503 SERVICE_UNAVAILABLE` with `Retry-After`
     when the database cannot be reached.
   - Login rate limit per client address: 20 attempts per minute (Bucket4j token
     bucket, in memory, bounded with Caffeine), `429 RATE_LIMITED` with `Retry-After`.
     The address is the TCP peer's; trusting `X-Forwarded-For` from a known proxy comes
     with the deployment (Phase 9).
   - Strict request bodies: unknown fields are refused (`400 VALIDATION_FAILED`). Only
     the converter that reads requests is strict; responses, and the clients TPS uses
     to call the provider, stay lenient, so adding a response field never breaks a
     client.
   - NUL refused in JSON text (`400 VALIDATION_FAILED`) and control characters in query
     parameters (Spring Security's `StrictHttpFirewall`, `400 BAD_REQUEST`); a query
     string that cannot be parsed is a `400 BAD_REQUEST` too.
   - Request bodies limited to 64 KB (`413 PAYLOAD_TOO_LARGE`), checked before reading,
     chunked bodies included.
   - Tests that keep it so: every operation Spring MVC serves is called without
     credentials and must answer `401` unless it is on a short public list; `alg: none`
     tokens; injection attempts, impossible amounts, mass assignment, deep nesting.
     No error body may contain a stack trace, SQL, or a class name.
4. **Quality gates, split by speed.**
   - **On every push (Backend CI, minutes):** the build fails if line coverage drops
     under **90 %** or branch coverage under **80 %** (JaCoCo, whole application; the
     measured values when the gate was set were a few points above). The production
     image is scanned by **Trivy**; its findings go to the Security tab (SARIF) and the
     job fails on a CRITICAL vulnerability that has a fix. The image applies Alpine's
     security updates when it is built (`apk upgrade`), so fixes published after the
     base image reach it without waiting for a new base.
   - **Weekly, on demand and on release pull requests (Extended checks, slower):**
     **OWASP ZAP** scans the running API through its OpenAPI document, as an operator,
     and fails on a High risk alert; **k6** measures a performance baseline and fails
     if an operation's 95th percentile exceeds a generous threshold; **PIT** measures
     the mutation score of the domain code. These are not required checks: a scheduled
     run has no pull request to block, and on a release pull request a person reads
     them.
   - Scanners run from Docker images pinned by version and digest, not third-party
     actions: one less piece of third-party code with the repository's token.
5. **Mutation testing is reported, not enforced.** PIT runs only on the domain code
   and its unit tests (no database, minutes). A mutation score threshold would push
   toward tests written to kill mutants rather than to state rules; surviving mutants
   are read and either explained or fixed.
6. **One shared Spring context for integration tests.** Spring caches a test context
   per configuration; each one starts its own PostgreSQL container. Integration tests
   use exactly the same three annotations, so they share one context; a test that
   needs a different one (properties, spies, a controllable clock) says why. Five
   contexts with a database became four.

## Consequences

- Positive: the domain rules are checked against inputs nobody chose; a failure in the
  middle of an operation is proven to leave nothing partial; the API refuses what it
  cannot handle with a clear `4xx` or `503`, never a `500` that leaks its insides; a
  coverage drop or a fixable critical vulnerability stops a merge; slow checks still
  run every week and before every release. Four real defects were found and fixed.
- Negative: more tests, and a longer build (the shared context helps). The coverage
  threshold can make a useful refactoring that deletes tested code look like a
  regression; it is a floor, adjusted in a reviewed change when it must be. The rate
  limit is per instance and in memory. ZAP and k6 run against a GitHub-hosted runner,
  whose speed varies: k6 thresholds are guardrails against large regressions, not
  service levels.
- Follow-up: trusted proxy addresses and a shared rate-limit store with the deployment
  (Phase 9); Dependabot does not update images pinned inside workflows and scripts, so
  Trivy, ZAP and k6 are updated by hand (docs/testing.md).
