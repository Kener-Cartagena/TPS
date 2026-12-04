# Database

The PostgreSQL 18 schema of TPS, as created by the Flyway migrations in
[`backend/src/main/resources/db/migration`](../backend/src/main/resources/db/migration)
(`V1` to `V11`). Flyway owns the schema: it is never changed by hand, and Hibernate only
checks at startup that the entities match it (`ddl-auto: validate`). Why PostgreSQL and
Flyway: [ADR 0002](adr/0002-postgresql-and-flyway.md).

Each module owns its tables, and only its own code reads or writes them; another module
asks it through its public API. A foreign key may still point into another module's
tables: the database protects references the code never breaks.

## Money: ledger, accounts and transactions

```mermaid
erDiagram
    users ||--o{ journal_entries : "created_by"
    users ||--o{ account_holders : "created_by"
    users ||--o{ transactions : "created_by"

    ledger_accounts ||--o{ ledger_postings : "debited or credited by"
    journal_entries ||--|{ ledger_postings : "2 or more, balanced"
    account_holders ||--o{ accounts : "owns"
    ledger_accounts ||--|| accounts : "balance of"
    accounts ||--o{ account_status_changes : "history"
    accounts ||--o{ account_holds : "money on hold"

    accounts |o--o{ transactions : "source / destination"
    journal_entries |o--o| transactions : "posted by"
    transactions |o--o| transactions : "reversed by"
    transactions ||--|{ transaction_status_changes : "history"

    ledger_accounts {
        uuid id PK
        varchar code UK "e.g. SETTLEMENT-HNL"
        varchar type "ASSET, LIABILITY, ..."
        char currency "HNL, USD"
        numeric balance "never below 0 unless allow_negative"
        boolean allow_negative
        varchar status "OPEN, CLOSED"
        bigint version
    }
    journal_entries {
        uuid id PK
        varchar description
        timestamptz posted_at
        uuid created_by FK
    }
    ledger_postings {
        uuid id PK
        uuid journal_entry_id FK
        uuid ledger_account_id FK "with currency: composite FK"
        varchar direction "DEBIT, CREDIT"
        numeric amount "> 0"
        numeric balance_after
        bigint sequence_number
    }
    account_holders {
        uuid id PK
        varchar holder_type "PERSON, BUSINESS"
        varchar document_type "DNI, RTN, PASSPORT"
        varchar document_number "UNIQUE with document_type"
    }
    accounts {
        uuid id PK
        varchar account_number UK "check digits, mod 97"
        uuid holder_id FK
        varchar type "SAVINGS, CHECKING"
        char currency
        varchar status "ACTIVE, SUSPENDED, CLOSED"
        uuid ledger_account_id FK
        bigint version
    }
    account_status_changes {
        uuid id PK
        uuid account_id FK
        varchar from_status
        varchar to_status
        varchar reason
    }
    account_holds {
        uuid id PK
        uuid account_id FK
        uuid transaction_id UK "the payment"
        numeric amount
        varchar status "ACTIVE, CAPTURED, RELEASED"
    }
    transactions {
        uuid id PK
        varchar type "DEPOSIT, WITHDRAWAL, TRANSFER, REVERSAL, PAYMENT"
        varchar status "CREATED .. COMPLETED, REJECTED, PENDING, FAILED, REVERSED"
        numeric amount
        uuid source_account_id FK
        uuid destination_account_id FK
        uuid reversed_transaction_id FK
        varchar idempotency_key "UNIQUE with created_by"
        varchar request_hash "SHA-256 of the request"
        uuid journal_entry_id FK
        varchar rejection_code
        bigint version
    }
    transaction_status_changes {
        uuid id PK
        uuid transaction_id FK
        varchar from_status
        varchar to_status
        varchar reason
    }
```

The balance of a customer account is the balance of its ledger account: there is no
second copy to keep in sync. `ledger_accounts.balance` is updated in the same database
transaction as the postings, and `ledger_postings.balance_after` keeps the running
balance, so every balance can be recomputed from the postings (`GET
/api/v1/ledger/verification` does exactly that). The two settlement accounts
`SETTLEMENT-HNL` and `SETTLEMENT-USD` (`V4`) are the other side of the money entering
and leaving TPS.

## Payments and reconciliation

```mermaid
erDiagram
    transactions ||--o| payments : "a PAYMENT transaction"
    payments ||--o{ payment_attempts : "every call to the provider"
    reconciliation_runs ||--o{ reconciliation_statement_lines : "the statement as read"
    reconciliation_runs ||--o{ reconciliation_items : "one result per reference"
    payments |o--o{ reconciliation_items : "matched to"
    reconciliation_runs |o--o| reconciliation_runs : "superseded_by"

    payments {
        uuid transaction_id PK "= FK to transactions"
        varchar beneficiary_name
        varchar beneficiary_account
        varchar provider
        varchar provider_reference "UNIQUE with provider"
        int attempts
        timestamptz next_attempt_at "when the worker asks again"
        boolean retries_exhausted
    }
    payment_attempts {
        uuid id PK
        uuid transaction_id FK
        int attempt_number
        varchar outcome "APPROVED, DECLINED, FAILED, PENDING, UNKNOWN"
        int http_status
        bigint duration_ms
    }
    reconciliation_runs {
        uuid id PK
        varchar provider
        date business_date
        varchar status "RUNNING, COMPLETED, FAILED"
        boolean statement_complete
        int matched
        int settled
        int discrepancies
        uuid superseded_by FK
    }
    reconciliation_statement_lines {
        uuid id PK
        uuid run_id FK
        varchar reference
        numeric amount
        varchar status
    }
    reconciliation_items {
        uuid id PK
        uuid run_id FK
        varchar reference "UNIQUE with run_id"
        uuid payment_id FK
        varchar outcome "MATCHED, SETTLED_FROM_STATEMENT, AMOUNT_MISMATCH, ..."
        varchar review_status "NOT_REQUIRED, OPEN, RESOLVED"
        varchar resolution "ACKNOWLEDGED, PAYMENT_RELEASED"
        varchar resolution_note
    }
```

## Without relations

| Table | Module | What it holds |
|---|---|---|
| `users` | identity | Staff users: username, bcrypt hash, role, status, failed logins and lockout |
| `audit_events` | audit | Who did what and when: action, resource, actor, request id, details (`JSONB`). Append-only; the id is a `uuidv7()`, ordered by time (PostgreSQL 18) |
| `simulator_payments` | simulator | The simulated provider's own records, as a real provider would keep them: no foreign key to TPS, on purpose |

## What the database itself guarantees

Every important rule is checked twice: in Java, so the API answers with a clear error,
and by PostgreSQL, so it also holds for any SQL that bypasses the application. The full
tables are in each module's document; the main ones:

| Guarantee | How | Details |
|---|---|---|
| Every journal entry balances (debits = credits), in one currency | deferred constraint trigger, checked at `COMMIT` | [ledger.md](ledger.md#rules-and-where-they-are-enforced) |
| A customer account never goes negative | `CHECK (allow_negative OR balance >= 0)` | [ledger.md](ledger.md#rules-and-where-they-are-enforced) |
| A posting is in its account's currency | composite foreign key `(ledger_account_id, currency)` | [ledger.md](ledger.md#rules-and-where-they-are-enforced) |
| History is never changed or deleted: entries, postings, status changes, attempts, statements, audit events | triggers reject `UPDATE`, `DELETE` and `TRUNCATE` | each document |
| One operation per user and idempotency key | `UNIQUE (created_by, idempotency_key)` | [transactions.md](transactions.md#database-guarantees-migrations-v6-v7-and-v8) |
| At most one completed reversal per transaction | partial `UNIQUE` index | [transactions.md](transactions.md#database-guarantees-migrations-v6-v7-and-v8) |
| What was requested never changes; a final status is final | trigger `tps_guard_transaction_update` | [transactions.md](transactions.md#database-guarantees-migrations-v6-v7-and-v8) |
| A hold ends once: `ACTIVE → CAPTURED` or `RELEASED` | `CHECK`, trigger | [payments.md](payments.md#database-guarantees-migrations-v8-and-v9) |
| One reconciliation run at a time per provider and day | partial `UNIQUE` index | [reconciliation.md](reconciliation.md#database-guarantees-migration-v11) |

## Migrations

| Migration | Creates |
|---|---|
| `V1` | Baseline: the schema's description |
| `V2` | `users` |
| `V3` | `ledger_accounts`, `journal_entries`, `ledger_postings`, balance and immutability triggers |
| `V4` | The settlement ledger accounts, with fixed ids |
| `V5` | `account_holders`, `accounts`, `account_status_changes` |
| `V6` | `transactions`, `transaction_status_changes` |
| `V7` | Transfers and reversals: `reversed_transaction_id`, their rules |
| `V8` | `account_holds`, `payments`, `payment_attempts` |
| `V9` | `simulator_payments` |
| `V10` | `audit_events` |
| `V11` | `reconciliation_runs`, `reconciliation_statement_lines`, `reconciliation_items` |

A merged migration is never edited: the **Migration guard** CI job fails if one is
modified, renamed or deleted, or if a new one is out of order. A change is always a new
migration.
