# Testing

How TPS is tested, which test proves each financial rule, how to run every suite, and
what is known not to be covered. The reasoning behind the strategy and the quality gates
is in [ADR 0012](adr/0012-testing-strategy-quality-gates-and-hardening.md).

## Strategy

Tests are written with the code, in every phase. Money is involved, so a rule is not
considered implemented until a test fails when the rule is broken, and the most important
rules are checked in two places: in the application and in PostgreSQL itself (constraints
and triggers), each with its own tests.

| Level | What it checks | Runs against | Examples |
|---|---|---|---|
| Unit | Domain rules, one class at a time | Plain Java, no Spring, no database | `MoneyTests`, `TransactionTests`, `RetryPolicyTests` |
| Property-based | Rules that must hold for **every** input, on hundreds of generated ones | Plain Java (jqwik) | `MoneyPropertyTests`, `JournalEntryPropertyTests` |
| Web slice | Who may call each endpoint; error format | Spring MVC only, services mocked | `*AuthorizationMatrixTests`, `GlobalExceptionHandlerTests` |
| Database constraints | PostgreSQL refuses what the application must never write, even if the application tried | Real PostgreSQL (Testcontainers) | `LedgerDatabaseConstraintsTests` |
| Integration / API | Each operation end to end, through HTTP, with the real database | Whole application, random port | `TransactionsIntegrationTests`, `PaymentsIntegrationTests` |
| Concurrency | Racing requests never overdraw, deadlock, or apply twice | Whole application, many threads | `TransactionConcurrencyTests`, `PaymentConcurrencyTests` |
| Model-based | Random sequences of operations through the API match a model's prediction | Whole application | `RandomOperationsTests` |
| Failure and recovery | A failure in the middle of an operation leaves nothing partial; an unreachable database | Whole application, injected faults | `FailureAndRecoveryTests` |
| Security | No accidental public endpoint, forged tokens, hostile input | Whole application | `EndpointExposureTests`, `HostileInputTests` |
| Architecture | Module boundaries (Spring Modulith) | Class files | `ModularityTests` |
| Production image | The image that would be deployed starts and does its main job | Docker image, `prod` profile | `.github/scripts/smoke-test.sh` |

Every test that moves money ends by verifying the whole ledger (`LedgerVerifier`): every
journal entry balanced, every stored balance equal to the sum of its postings.

### Numbers

At the end of Phase 8 (`./mvnw verify`, about 3 minutes on a laptop):

| | Tests |
|---|---:|
| Unit (plain Java, including architecture) | 259 |
| Property-based (each one runs hundreds of generated cases) | 16 |
| Web slice (authorization matrices, error handling) | 209 |
| Integration (whole application with PostgreSQL) | 231 |
| **Total**, in 59 classes | **715** |

Line coverage 93.5 %, branch coverage 82.9 % (see [Coverage](#coverage)).

## Financial invariants and the tests that prove them

The invariants of [PLAN.md §9](PLAN.md#9-testing-strategy), and the others TPS relies on.

| Invariant | Enforced by | Proved by |
|---|---|---|
| Total debits equal total credits in every journal entry | `JournalEntry` (application); deferred constraint trigger (database) | `JournalEntryPostingTests.unbalancedEntryIsRejected`, `LedgerDatabaseConstraintsTests.unbalancedEntryCannotBeCommitted`, `JournalEntryPropertyTests` (random entries, some off by a cent, against an independent model: the trial balance is always zero) |
| A stored balance always equals the sum of its postings | `LedgerAccount` running balances; `LedgerVerifier` | `JournalEntryPropertyTests`, `LedgerIntegrationTests.verificationDetectsABalanceChangedWithSql`, the ledger check after every money test |
| A completed transfer debits the source and credits the destination, in one entry | `TransactionService` | `TransfersAndReversalsIntegrationTests.aTransferMovesTheMoneyBetweenTheAccountsInOneJournalEntry`, `RandomOperationsTests` |
| A repeated idempotency key never creates another operation | `transactions.idempotency_key` unique; request fingerprint | `TransactionsIntegrationTests.aRetryReturnsTheFirstResultAndMovesNoMoney`, `aKeyCannotBeReusedForADifferentRequest`, `TransactionConcurrencyTests.theSameKeyMovesMoneyExactlyOnce`, `PaymentsIntegrationTests.aRetryWithTheSameKeyReturnsThePaymentAndNeverPaysTwice`, `RequestFingerprintPropertyTests` |
| A failed operation leaves no partial movement | One database transaction per operation | `FailureAndRecoveryTests` (failure injected *after* posting: nothing recorded, the key can be retried), `TransactionConcurrencyTests.anOperationThatWaitsTooLongForALockGivesUpAndLeavesNoTrace`, `LedgerIntegrationTests.rejectedEntriesRecordNothing` |
| No account spends beyond its available balance | `LedgerAccount` (application); `CHECK` constraint (database); lock order | `TransactionConcurrencyTests.racingWithdrawalsNeverOverdrawAndEveryRefusalIsRecorded`, `racingTransfersNeverOverdrawTheSource`, `LedgerConcurrencyTests.racingDebitsNeverOverdrawAnAccount`, `PaymentConcurrencyTests.heldMoneyIsNeverSpentTwice`, `JournalEntryPropertyTests`, `RandomOperationsTests` |
| History is never changed: entries, postings and transactions are append-only | Database triggers | `LedgerDatabaseConstraintsTests.postingsCannotBeChangedOrDeleted`, `journalEntriesCannotBeChangedOrDeleted`, `TransactionsDatabaseConstraintsTests.whatWasRequestedNeverChanges`, `aFinalStatusIsFinal`, `transactionsAndTheirHistoryAreNeverDeleted` |
| A transaction is reversed at most once, and only once it completed | `TransactionStatus` state machine; unique reversal | `TransfersAndReversalsIntegrationTests.aTransactionIsReversedOnlyOnceAndEveryAttemptIsRecorded`, `TransactionConcurrencyTests.racingReversalsOfOneTransactionReverseItExactlyOnce`, `TransactionStatusPropertyTests` |
| A payment approved by the provider is completed exactly once, whatever fails in between | Same provider reference on every attempt; worker | `FailureAndRecoveryTests.anApprovalThatCouldNotBeRecordedIsCompletedOnceWhenTheProviderIsAskedAgain`, `PaymentsIntegrationTests.aTimeoutNeverReleasesTheMoneyAndTheRetryFindsThePaymentPaidOnce`, `PaymentConcurrencyTests.aPaymentDueForSeveralWorkersAtOnceIsPaidOnce` |
| Money never mixes currencies, and has at most two decimals | `Money` | `MoneyPropertyTests`, `LedgerDatabaseConstraintsTests.entryMixingCurrenciesCannotBeCommitted` |

## Tests that search for cases

### Property-based tests (jqwik)

A property is a rule stated for all inputs; jqwik generates many of them (1000 tries per
property, 500 random books for the ledger) and, when one fails, **shrinks** it to the
smallest input that still fails and prints the seed to replay it.

| Class | Properties |
|---|---|
| `MoneyPropertyTests` | Addition is commutative and associative, subtraction undoes addition, the scale is always 2, a third decimal is refused, two currencies never mix |
| `TransactionStatusPropertyTests` | Random walks over the state machine: no status repeats, at most 5 steps, `REVERSED` only after `COMPLETED`, the statuses with no way out are exactly the final outcomes |
| `RequestFingerprintPropertyTests` | Deterministic; any change in any part changes it; moving text from one part to the next changes it; absent, empty and `-` are different |
| `JournalEntryPropertyTests` | 500 random books of up to 40 entries (1 in 5 deliberately unbalanced): what is posted is exactly what an independent model accepts, a refused entry changes nothing, the trial balance is zero, no customer account goes negative, running balances add up |

Classes are named `*PropertyTests` (so Maven runs them). jqwik keeps the seeds of
recent failures in `backend/.jqwik-database` (not committed) and tries them first on the
next run.

### Model-based test

`RandomOperationsTests` drives the running application through its API with a random
sequence of 80 operations (deposits, withdrawals, transfers, reversals of an earlier
operation, approved and declined payments) on five accounts in two currencies, three
times per build. Before each request, a model kept by the test predicts the outcome
(completed, `INSUFFICIENT_FUNDS`, `PAYMENT_DECLINED`, not reversible, already reversed)
and the new balances; the test fails at the first difference, printing the step and the
seed. At the end every balance, every status, and the ledger are checked. The seed is
random on each run and printed; to replay a failure, run it with `-Dtps.test.seed=<seed>`.

## Failure and recovery

`FailureAndRecoveryTests` injects failures into the real beans with Mockito spies:

- **After the journal entry is posted**, the operation throws: the response is `500`,
  no money moved, nothing was recorded, and the same idempotency key succeeds afterwards.
  The same for a reversal: the original stays `COMPLETED`.
- **The provider approves a payment, and recording the approval fails:** the payment
  stays `PENDING` with its money on hold; the worker asks the provider again, with the
  same reference, and completes it once (one payment at the provider, one journal entry).
- **The database becomes unreachable** (its container is paused): readiness reports
  `503` (liveness stays `200`, so the orchestrator does not restart a healthy process),
  requests fail in seconds with `503 SERVICE_UNAVAILABLE` and `Retry-After`, and once
  the database is back the same request, with the same key, succeeds.

## Security tests

| Class | What it checks |
|---|---|
| `EndpointExposureTests` | Every operation Spring MVC serves (found by asking Spring itself, so a new endpoint is covered the day it is added) answers `401` without credentials, unless it is on a short explicit public list; only `health` and `info` actuator endpoints exist; every response carries the security headers; an `alg: none` token is refused |
| `HostileInputTests` | Injection attempts in filters (`400`, or no results for free text), impossible amounts (`1e400`, `NaN`, `0x10`, full-width digits...), the NUL character, Unicode text stored as sent, fields a client must not set (`balance`, `status`), 20 000 levels of nesting, malformed idempotency keys; no error body contains a stack trace, SQL or a class name |
| `*AuthorizationMatrixTests` | Each permission of each role on each endpoint (one per module) |
| `GlobalExceptionHandlerTests` | Every error becomes a Problem Details response with its code: unknown fields, bodies over 64 KB, `429` with `Retry-After`, `503` when the database is unreachable |
| `LoginRateLimiterTests` | The per-address login limit, its refill, and that addresses are counted apart |
| `JwtTokenTests` | Expired and tampered tokens, tokens signed with another key, from another issuer, or with an unknown role |

Defects found in Phase 8, and fixed: text with a NUL character reached PostgreSQL and
failed there with a `500`; the database connection had no timeouts, so an unreachable
database hung requests for minutes; logins were not limited per client address; and,
found by the first ZAP scan, a query string with a parameter without a name (`?=`) was a
`500` (now `400`, and a case of `HostileInputTests`). See
[security.md](security.md#hardening-against-hostile-input).

### Security scans

| Scan | What | When | Fails on |
|---|---|---|---|
| CodeQL | The source code and the workflow files | Every push and pull request, weekly | Findings in the Security tab |
| Dependency review | Dependencies a pull request adds | Pull requests | A known vulnerability, moderate or worse |
| Trivy (*Image scan*) | Every package of the production image: Alpine and the Java libraries | Every push and pull request | A CRITICAL vulnerability with a fix available |
| OWASP ZAP (*Security scan*) | The running API, through its OpenAPI document, logged in as an operator | Weekly, on demand, pull requests to `main` | A High risk alert |
| Secret scanning (GitHub) | Every push | Always | A known kind of secret: the push is refused |

First results (Phase 8), and what was done about them:

- **Trivy** found 9 HIGH vulnerabilities, none CRITICAL, all in Alpine packages of the
  base image (OpenSSL, BusyBox) with fixed versions already published. The image now
  runs `apk upgrade` when it is built: 0 vulnerabilities left.
- **ZAP** found that a query string with a parameter without a name (`?=`) was a `500`
  (now `400`), and that responses lacked `Cross-Origin-Resource-Policy` (now
  `same-origin`). The scan after the fixes: no alert above Informational. The
  informational ones are expected: `4xx` answers to its attacks, the login operation,
  and `Cache-Control: no-store` on every response.

## Performance baseline

`backend/src/test/k6/baseline.js` runs, against the production image with PostgreSQL
(`docker compose`), a 15 second warm-up that is not measured (the JVM compiles the hot
code first), then four scenarios of 30 seconds, one after the other: 10 users depositing
into 20 accounts, 5 users transferring between the **same two accounts** (every request
waits for the same row locks: the worst case), 5 users paying through the simulated
provider, 10 users reading balances and transaction lists. Every request must succeed,
and the 95th percentile of each operation must stay under a threshold set at about
three times the measured value (more for deposits, whose tail is long): a guardrail
against large regressions, not a
service level.

First measurement (Phase 8; a laptop, Docker Desktop, the production image with the
default settings). The weekly run writes its own numbers to its run summary, and keeps
`k6-summary.json` as an artifact for 90 days.

| Operation | Users | Requests in 30 s | Median | p95 | p99 | p95 must stay under |
|---|---:|---:|---:|---:|---:|---:|
| Deposit | 10 | 4006 | 22 ms | 187 ms | 1198 ms | 600 ms |
| Transfer (same 2 accounts) | 5 | 3699 | 24 ms | 100 ms | 257 ms | 600 ms |
| Payment (through the simulator, over HTTP) | 5 | 2034 | 71 ms | 103 ms | 128 ms | 400 ms |
| Balance | 10 | 12987 | 8 ms | 16 ms | 24 ms | 100 ms |
| Transaction list (20 per page) | 10 | 12987 | 12 ms | 22 ms | 31 ms | 150 ms |

No request failed. What the numbers say:

- **Deposits wait for each other** although they go to 20 different accounts: every
  deposit also posts to the settlement account of its currency (`SETTLEMENT-HNL`), and
  locks it. Their long tail (p99 above 1 s) is that queue. It is the known limitation
  "settlement accounts are serialization points" of [ledger.md](ledger.md#known-limitations),
  now measured: about 130 deposits per second on one currency.
- **Transfers between the same two accounts** queue on the same two rows, in a fixed
  order, and never deadlock nor fail.
- **A payment** spends most of its time in the HTTP call to the provider, made outside
  any database transaction.
- **Reads** (by primary key, and one indexed, paginated query) stay in tens of
  milliseconds.

## Mutation testing

Coverage tells which lines the tests run, not whether they would notice a bug there. PIT
plants small bugs ("mutants": a `<` becomes `<=`, a condition is negated, a return value
replaced) in the domain code and runs its unit tests against each one. A mutant that no
test notices **survived**: either a test is missing, or the change makes no observable
difference.

First measurement (Phase 8): **216 mutants, 179 detected (82 %), 7 survived, 30 not
covered by a unit test**, in 30 seconds.

| Class | Mutants | Detected | Score |
|---|---:|---:|---:|
| `Money`, `Currency` | 27 | 27 | 100 % |
| `TransactionStatus`, `TransactionType` | 33 | 33 | 100 % |
| `RequestFingerprint` | 4 | 4 | 100 % |
| `JournalEntry` | 24 | 22 | 91 % |
| `Transaction` | 46 | 39 | 84 % |
| `LedgerAccount` | 31 | 26 | 83 % |
| `ProviderAnswer` | 9 | 7 | 77 % |
| `RetryPolicy` | 18 | 13 | 72 % |
| `TransactionStatusChange` | 10 | 5 | 50 % |
| `Posting` | 9 | 3 | 33 % |

It runs on the domain and the rules that money depends on (`shared.money`,
`ledger.domain`, `transactions.domain`, the payment retry policy and the provider answer
classification), with their unit tests only, so it takes about a minute. The score is
reported, not enforced (ADR 0012).

Every surviving mutant was read. The first run had 11; four showed missing tests (the
exact length limits of a description, a rejection code and a ledger account name, and
which accounts may go negative), now added. The 7 left:

- **4 are equivalent**: the change cannot be observed. `Transaction.truncate` with `<`
  instead of `<=` cuts a text that already fits to the same text; in
  `RetryPolicy.backoff`, stopping the doubling at the cap one step later gives the same
  capped wait; in `RetryPolicy.nextAttempt`, the jitter range loses its last
  millisecond.
- **3 are checked by integration tests only**: `JournalEntry.getCreatedBy` and the
  `ProviderAnswer.approved` and `pending` factories, used by the provider adapter, whose
  tests (`PaymentsIntegrationTests`) PIT does not run.

The 30 mutants without coverage are in the same situation: `Posting`,
`TransactionStatusChange` and the repository projection are built by the database layer
and checked by the integration tests.

## How to run each suite

From `backend/`, with Docker running:

```bash
./mvnw verify                                  # everything: unit, property, integration,
                                               # security, failure tests + coverage gate
./mvnw test -Dtest='*PropertyTests'            # property-based tests only (seconds)
./mvnw test -Dtest=RandomOperationsTests -Dtps.test.seed=8417234   # replay a model run
./mvnw test-compile org.pitest:pitest-maven:mutationCoverage       # mutation testing
                                               # report: target/pit-reports/index.html
```

From the repository root, against the production image:

```bash
docker compose --profile app up --build --wait
bash .github/scripts/smoke-test.sh             # smoke test
bash .github/scripts/zap-api-scan.sh           # OWASP ZAP scan, reports in zap-reports/
docker run --rm --network host -v "$PWD/backend/src/test/k6:/scripts" \
  grafana/k6 run /scripts/baseline.js          # performance baseline
docker compose --profile app down --volumes
```

(`--network host` lets the container reach `localhost:8080`; on Docker Desktop for
Windows and macOS it needs host networking enabled, or use
`-e BASE_URL=http://host.docker.internal:8080` instead.)

The scanner images (Trivy, ZAP, k6) are pinned by version and digest in
`.github/workflows/backend-ci.yml`, `.github/workflows/extended-checks.yml` and
`.github/scripts/zap-api-scan.sh`. Dependabot does not see images named there: to update
one, take the new version's digest (`docker buildx imagetools inspect <image>:<version>`)
and change version and digest together.

## Coverage

The build fails if line coverage of the whole application drops under **90 %** or branch
coverage under **80 %** (JaCoCo, `./mvnw verify`). Both are floors set a few points
below the measured values when the gate was introduced, so that coverage does not erode
silently; they are not targets. The report per class is
`backend/target/site/jacoco/index.html`, and the CI run summary lists it per module.

## Spring contexts

Starting the application for a test takes seconds and a PostgreSQL container of its own.
Spring caches the started application ("context") and reuses it for every test class
configured the same way, so integration tests use exactly the same three annotations:

```java
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
```

Four contexts with a database are started per build, each for a reason:

| Context | Used by | Why it is different |
|---|---|---|
| Shared | Every integration, API, constraint, concurrency, security and model-based test | — |
| Short lock timeout | `TransactionConcurrencyTests` | `lock-timeout=2s`, so the test of an operation that waits too long for a lock takes 2 s, not 5 |
| Reconciliation | `ReconciliationIntegrationTests` | A clock the test moves (`MutableClock`), and 2 payment attempts instead of 8 |
| Failure injection | `FailureAndRecoveryTests` | Spies on the real beans, short database timeouts, and a database it pauses |

Web slice tests (`@WebMvcTest`) start only Spring MVC, in less than a second each, with
no database.

## Known limitations

What is deliberately not done, or not covered, in one place. Each item links to where it
is explained.

**Testing**

- **The performance baseline is not a load test.** It measures one instance on a shared
  GitHub runner; numbers vary from run to run and say nothing about capacity in
  production. No soak, spike or stress tests.
- **ZAP sees what the OpenAPI document describes.** It does not log in as each role,
  nor follow business flows (an account, then a deposit on it); with random ids most of
  its requests end in `404`. It is a safety net for generic web weaknesses, not a
  penetration test.
- **Mutation testing covers the domain only**, with unit tests. Application services
  and controllers are checked by integration tests, which PIT does not run (too slow).
- **The model-based test uses one thread.** Concurrency has its own targeted tests, but
  no random concurrent schedule is explored.
- **Failures are injected at chosen points**, not everywhere: a crash of the process
  itself (not an exception) is covered by the design (one database transaction per
  step, pending payments resumed by the worker), not by a test that kills the JVM.

**Security** ([security.md](security.md#known-limitations))

- Tokens cannot be revoked before they expire, and there are no refresh tokens.
- The login rate limit counts the TCP peer's address, per instance, in memory: behind a
  proxy it must trust `X-Forwarded-For` from that proxy (Phase 9).
- No password reset by an administrator.

**Operations**

- The audit trail is never archived ([security.md](security.md#known-limitations)).
- One payment provider (the simulator), polled rather than notified; no refunds, fees or
  incoming payments ([payments.md](payments.md#known-limitations)).
- Reconciliation matches by reference only, and corrections (refunds, adjustments,
  four-eyes approval) happen outside TPS
  ([reconciliation.md](reconciliation.md#known-limitations)).
- No metrics or alerting yet: the log events to alert on are named, the platform comes
  with the deployment (Phase 9, [ADR 0011](adr/0011-audit-trail-and-operational-logs.md)).
