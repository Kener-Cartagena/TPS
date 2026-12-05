# Demo

Eight short scenarios that show what TPS does, with real requests and responses. They
can be followed by hand (Swagger UI or `curl`), or run all at once with
[`scripts/demo.sh`](../scripts/demo.sh), which prints every request and response and
checks every outcome. CI runs that same script against every pull request's image and
after every deployment ([ci-cd.md](ci-cd.md)), so the behaviour shown here is the
behaviour of the code.

## Where to try it

| | Public demo | Your computer |
|---|---|---|
| Start | Nothing to install: <https://tps-demo.onrender.com> | `docker compose --profile app up --build` ([README](../README.md#run-it)) |
| Dashboard | <https://tps-dashboard-theta.vercel.app> | `npm run dev` in `frontend/` → <http://localhost:5173> ([frontend.md](frontend.md#run-it)) |
| Swagger UI | <https://tps-demo.onrender.com/swagger-ui.html> | <http://localhost:8080/swagger-ui.html> |
| Operator (moves money) | `operator.demo` / `operator-demo-password` | the same, once `scripts/demo.sh` created it |
| Auditor (reads the books) | `auditor.demo` / `auditor-demo-password` | the same |
| Administrator (users only) | not published | `admin` / `admin-local-password` |

The public demo sleeps after 15 minutes without visitors: the first request then takes
about a minute and a half. Everything in it is simulated, including the payment
provider, and other visitors use it too.

**In the dashboard:** pick the operator on the login page. Scenarios 2 to 6 can be
followed there too: *Holders* (register, open accounts), *Operations* (deposit,
transfer), a transaction's page (reverse it), *Payments* (a beneficiary account ending
in `9002` is answered later, and the payment's page follows it until then). The
dashboard sends the `Idempotency-Key` itself.

**In Swagger UI:** open `POST /api/v1/auth/tokens` → *Try it out* → log in as the
operator → copy `accessToken` → **Authorize** (top right) → paste it. Every operation
that moves money asks for an `Idempotency-Key`: type any new value (e.g. `my-first-deposit`).

**All at once:**

```bash
# Your computer (creates the demo users with the local administrator)
bash scripts/demo.sh

# The public demo (the users exist already)
BASE_URL=https://tps-demo.onrender.com ADMIN_PASSWORD= bash scripts/demo.sh
```

It needs `bash`, `curl` and `jq`. Without them (e.g. on Windows without Git Bash), run it
in a container: `docker run --rm -it -v "$PWD:/repo" -w /repo -e BASE_URL=... alpine:3 sh -c
"apk add -q bash curl jq && bash scripts/demo.sh"` (for your local TPS, add
`--network tps_default` and use `BASE_URL=http://backend:8080`).

The examples below come from one run of the script; ids and times differ in every run.

## 1. Users and roles

The administrator creates users; it cannot move money (segregation of duties). The
operator works with accounts and money; the auditor only reads. Logging in gives a token
valid for 30 minutes:

```http
POST /api/v1/auth/tokens
{"username": "operator.demo", "password": "operator-demo-password"}

200 OK
{"accessToken": "eyJ...", "tokenType": "Bearer", "expiresIn": 1800, "expiresAt": "2026-12-04T19:54:51Z"}
```

Every other request sends `Authorization: Bearer <accessToken>`. Roles and permissions:
[security.md](security.md).

## 2. Accounts and a deposit

A holder (a person or a business, with a DNI, RTN or passport), then an account. The
account number has check digits; its balance lives in the ledger.

```http
POST /api/v1/accounts
{"holderId": "01a24284-39db-...", "type": "SAVINGS", "currency": "HNL"}

201 Created
{"id": "01a24284-9648-...", "accountNumber": "100000005137", "type": "SAVINGS",
 "currency": "HNL", "status": "ACTIVE", "ledgerAccountId": "01a24284-3a3f-...", ...}
```

```http
POST /api/v1/deposits
Idempotency-Key: demo-deposit-1
{"accountId": "01a24284-9648-...", "amount": "1000.00", "currency": "HNL", "description": "Salary"}

201 Created
{"id": "01a24284-96ca-...", "type": "DEPOSIT", "status": "COMPLETED", "amount": "1000.00",
 "currency": "HNL", "destinationAccountId": "01a24284-9648-...",
 "journalEntryId": "01a24284-96d1-...", "processedAt": "2026-12-04T19:25:15.345307Z", ...}
```

The deposit is a balanced journal entry: debit `SETTLEMENT-HNL`, credit the account
([ledger.md](ledger.md)).

## 3. Idempotency: retrying is safe

A client whose request timed out cannot know whether the money moved. It sends the same
request with the same `Idempotency-Key`:

```http
POST /api/v1/deposits
Idempotency-Key: demo-deposit-1
{... the same body ...}

201 Created
Idempotent-Replayed: true
{"id": "01a24284-96ca-...", ... the same transaction ...}
```

Nothing is processed again: the balance is still `1000.00`. The same key with another
amount is refused, because it is not a retry:

```http
POST /api/v1/deposits
Idempotency-Key: demo-deposit-1
{"accountId": "01a24284-9648-...", "amount": "9000.00", "currency": "HNL", "description": "Salary"}

422 Unprocessable Content
{"code": "IDEMPOTENCY_KEY_REUSED",
 "detail": "This Idempotency-Key was already used for a different request. Use a new key for every new operation.",
 "status": 422, "requestId": "4b42b13d-...", ...}
```

How: [transactions.md](transactions.md#idempotency-safe-retries).

## 4. Transfers, and a refused one

```http
POST /api/v1/transfers
Idempotency-Key: demo-transfer-1
{"sourceAccountId": "<Ana>", "destinationAccountId": "<Luis>", "amount": "300.00", "currency": "HNL"}

201 Created
{"type": "TRANSFER", "status": "COMPLETED", "amount": "300.00", "journalEntryId": "...", ...}
```

More than the balance is refused, and the refusal is kept, with its reason:

```http
POST /api/v1/transfers
Idempotency-Key: demo-transfer-2
{"sourceAccountId": "<Ana>", "destinationAccountId": "<Luis>", "amount": "5000.00", "currency": "HNL"}

422 Unprocessable Content
{"code": "INSUFFICIENT_FUNDS", "detail": "The account does not have enough funds for this operation.",
 "transactionId": "01a24284-97af-...", ...}
```

`GET /api/v1/transactions/01a24284-97af-...` shows it as `REJECTED`, with no journal
entry: no money moved. The debit and the credit of a transfer happen together or not at
all, and two transfers in opposite directions at the same time never deadlock
([transactions.md](transactions.md#sequence-a-transfer-and-its-retry)).

## 5. Reversals

History is never edited. A mistaken transfer is corrected by a new `REVERSAL`
transaction with the opposite entry:

```http
POST /api/v1/transactions/<transfer id>/reversals
Idempotency-Key: demo-reversal-1
{"reason": "Sent to the wrong account"}

201 Created
{"type": "REVERSAL", "status": "COMPLETED", "reversedTransactionId": "<transfer id>", ...}
```

The transfer becomes `REVERSED`. A second reversal of it is refused with
`422 TRANSACTION_ALREADY_REVERSED`, even if two operators try at the same instant.

## 6. Payments through the provider

Payments leave TPS through a payment provider (simulated). The last digits of the
beneficiary's account choose the simulator's answer ([payments.md](payments.md#the-simulated-provider)):

| Beneficiary ends in | The provider | TPS answers |
|---|---|---|
| anything else, e.g. `0001` | approves at once | `201 COMPLETED` |
| `9001` | declines | `422 PAYMENT_DECLINED` with the provider's code; the hold is released |
| `9002` | says "pending", approves later | `202 PENDING`; the background worker completes it |

```http
POST /api/v1/payments
Idempotency-Key: demo-payment-2
{"sourceAccountId": "<Ana>", "amount": "100.00", "currency": "HNL", "description": "Invoice",
 "beneficiary": {"name": "Demo Supplier", "accountNumber": "HN00DEMO00009001"}}

422 Unprocessable Content
{"code": "PAYMENT_DECLINED", "providerCode": "BENEFICIARY_ACCOUNT_CLOSED",
 "detail": "The provider declined the payment: The beneficiary account is closed.",
 "transactionId": "01a24284-9967-...", ...}
```

A pending payment holds its amount: the **available** balance drops at once, the
**ledger** balance only when the provider pays. A second later the worker asked again
with the same reference, and `GET /api/v1/payments/{id}` shows `COMPLETED` after 2
attempts. Ana's balance: `1000.00 − 200.00 − 150.00 = 650.00`.

## 7. Reconciliation: when the answer is lost

Beneficiary `…9007`: the provider pays, but every answer to TPS is lost (a timeout). TPS
never releases money it is unsure about:

```http
GET /api/v1/accounts/<Ana>/balance

200 OK
{"ledgerBalance": "650.00", "availableBalance": "600.00", ...}
```

The provider's daily statement settles it. Reconciling the day (automatic every day at
00:30 UTC, or by hand):

```http
POST /api/v1/reconciliation/runs
{"date": "2026-12-04"}

201 Created
{"status": "COMPLETED", "businessDate": "2026-12-04", "statementLines": 4495,
 "tpsPayments": 4495, "matched": 4494, "settled": 1, "discrepancies": 0, ...}
```

The payment is now `COMPLETED` (outcome `SETTLED_FROM_STATEMENT`) and the balance
`600.00`. Any real difference (missing, duplicated, another amount or status) stays open
for a person: [reconciliation.md](reconciliation.md).

## 8. The auditor

```http
GET /api/v1/ledger/verification

200 OK
{"consistent": true, "journalEntriesChecked": ..., "accountsChecked": ...,
 "unbalancedJournalEntries": [], "accountMismatches": [], ...}
```

The verification recomputes every balance from the postings and checks that every
journal entry balances. `GET /api/v1/audit-events` lists who did what (logins, users,
accounts, reconciliation runs, denied access). The auditor cannot move money:

```http
POST /api/v1/deposits
Authorization: Bearer <auditor's token>

403 Forbidden
{"code": "ACCESS_DENIED", ...}
```

…and that attempt is itself recorded in the audit trail.
