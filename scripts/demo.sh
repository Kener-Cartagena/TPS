#!/usr/bin/env bash
# =============================================================================
# TPS demonstration: the main scenarios, run against a live TPS through its public API.
#
# Every request and every response is printed, so the output reads as a walkthrough of
# what TPS does (docs/demo.md explains each scenario). Every outcome is also CHECKED: the
# script stops at the first answer that is not the expected one. That makes it three
# things at once:
#   - a demonstration, run by anyone against their local TPS or the public demo;
#   - the end of the Smoke test CI job, against the production image (smoke-test.sh);
#   - the check after every deployment, which also leaves demo data behind (deploy.yml).
#
# Scenarios:
#    1. Demo users: an operator and an auditor (only with administrator credentials).
#    2. Two customer accounts are opened, and one gets a deposit.
#    3. Idempotency: the same deposit sent again moves no money; the same key with
#       another amount is refused.
#    4. A transfer, and one refused for insufficient funds (recorded as REJECTED).
#    5. A reversal of the transfer, and a second reversal that is refused.
#    6. Payments through the simulated provider: approved, declined, pending (completed
#       by the background worker).
#    7. A payment whose answer is lost, settled by reconciling the provider's statement.
#    8. The auditor verifies the ledger and reads the audit trail.
#
# Usage (needs bash, curl and jq; on Windows, Git Bash with jq, or see docs/demo.md):
#   bash scripts/demo.sh                                  # local TPS, default users
#   BASE_URL=https://<demo-host> OPERATOR_PASSWORD=... AUDITOR_PASSWORD=... \
#     bash scripts/demo.sh                                # the public demo
#
# Settings (environment variables; the defaults suit docker-compose.yml):
#   BASE_URL           http://localhost:8080
#   ADMIN_USERNAME     admin
#   ADMIN_PASSWORD     admin-local-password. Empty: skip scenario 1 (the demo users
#                      must exist already, as on the public demo).
#   OPERATOR_USERNAME  operator.demo        OPERATOR_PASSWORD  operator-demo-password
#   AUDITOR_USERNAME   auditor.demo         AUDITOR_PASSWORD   auditor-demo-password
#   QUIET              empty. Any value: print the checks only, not the bodies.
#
# Everything it creates has a fresh name and Idempotency-Key, so it can run any number
# of times against the same database. It never prints a token or a password.
# =============================================================================
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
API="${BASE_URL}/api/v1"
ADMIN_USERNAME="${ADMIN_USERNAME:-admin}"
ADMIN_PASSWORD="${ADMIN_PASSWORD-admin-local-password}"
OPERATOR_USERNAME="${OPERATOR_USERNAME:-operator.demo}"
OPERATOR_PASSWORD="${OPERATOR_PASSWORD:-operator-demo-password}"
AUDITOR_USERNAME="${AUDITOR_USERNAME:-auditor.demo}"
AUDITOR_PASSWORD="${AUDITOR_PASSWORD:-auditor-demo-password}"
QUIET="${QUIET:-}"
# How long the background worker may take to complete the pending payment.
SETTLE_SECONDS=30

for tool in curl jq; do
  command -v "${tool}" > /dev/null || { echo "${tool} is required" >&2; exit 1; }
done

body_file="$(mktemp)"
headers_file="$(mktemp)"
trap 'rm -f "${body_file}" "${headers_file}"' EXIT

# ---- Output ------------------------------------------------------------------

# Colors only on a terminal (not in CI logs or files).
if [[ -t 1 ]]; then
  BOLD=$'\e[1m' DIM=$'\e[2m' GREEN=$'\e[32m' RED=$'\e[31m' RESET=$'\e[0m' JQ_COLOR=--color-output
else
  BOLD="" DIM="" GREEN="" RED="" RESET="" JQ_COLOR=--monochrome-output
fi

scenario() {
  echo
  echo "${BOLD}== $* ==${RESET}"
}

# A check that passed. DEMO_CHECKS lets a calling script (smoke-test.sh) list them.
ok() {
  echo "${GREEN}✔ $*${RESET}"
  if [[ -n "${DEMO_CHECKS:-}" ]]; then
    echo "$*" >> "${DEMO_CHECKS}"
  fi
}

fail() {
  echo "${RED}✘ $*${RESET}" >&2
  exit 1
}

# Prints a JSON document, indented, unless QUIET.
show() {
  if [[ -z "${QUIET}" && -n "$1" ]]; then
    jq "${JQ_COLOR}" . <<< "$1" 2> /dev/null | sed 's/^/    /' || echo "    $1"
  fi
}

# ---- HTTP --------------------------------------------------------------------

TOKEN=""
BODY=""
STATUS=""

# call <method> <path under /api/v1> <expected status> [JSON body] [Idempotency-Key]
# Sends the request (with TOKEN when set), prints it and its response, and fails unless
# the status is the expected one ("any": the caller checks STATUS itself). The response is left in BODY and its headers in
# headers_file.
call() {
  local method="$1" path="$2" expected="$3" data="${4:-}" key="${5:-}"
  local args=(--silent --show-error --max-time 60 --request "${method}"
              --output "${body_file}" --dump-header "${headers_file}" --write-out '%{http_code}'
              --header 'Accept: application/json')
  if [[ -n "${TOKEN}" ]]; then
    args+=(--header "Authorization: Bearer ${TOKEN}")
  fi
  if [[ -n "${data}" ]]; then
    args+=(--header 'Content-Type: application/json' --data "${data}")
  fi
  if [[ -n "${key}" ]]; then
    args+=(--header "Idempotency-Key: ${key}")
  fi

  echo "${DIM}→ ${method} /api/v1${path}${key:+  (Idempotency-Key: ${key})}${RESET}"
  # Never print a password: the login body is shown without it.
  if [[ "${path}" == /auth/tokens ]]; then
    show "$(jq -c '.password = "****"' <<< "${data}")"
  elif [[ "${path}" == /users ]]; then
    show "$(jq -c '.password = "****"' <<< "${data}")"
  else
    show "${data}"
  fi

  if ! STATUS="$(curl "${args[@]}" "${API}${path}")"; then
    fail "${method} ${path}: no response from ${BASE_URL}"
  fi
  BODY="$(cat "${body_file}")"
  echo "${DIM}← ${STATUS}${RESET}"
  if [[ "${path}" == /auth/tokens ]]; then
    show "$(jq -c '.accessToken = "****"' <<< "${BODY}" 2> /dev/null || true)"
  else
    show "${BODY}"
  fi
  if [[ "${expected}" != any && "${STATUS}" != "${expected}" ]]; then
    if [[ -n "${QUIET}" ]]; then
      echo "    ${BODY}"
    fi
    fail "${method} ${path}: expected HTTP ${expected}, got ${STATUS}"
  fi
}

# field <jq filter>: a value of the last response body.
field() {
  jq -r "$1" <<< "${BODY}"
}

# expect <jq filter> <expected value> <what is being checked>
expect() {
  local actual
  actual="$(field "$1")"
  if [[ "${actual}" != "$2" ]]; then
    fail "$3: expected $1 = $2, got ${actual}"
  fi
}

# header <name>: a header of the last response ('' if absent).
header() {
  grep -i "^$1:" "${headers_file}" | tail -n 1 | cut -d' ' -f2- | tr -d '\r' || true
}

login() {
  TOKEN=""
  call POST /auth/tokens 200 "$(jq -n --arg u "$1" --arg p "$2" '{username: $u, password: $p}')"
  TOKEN="$(field .accessToken)"
}

random_hex() {
  od -An -N"$1" -tx1 /dev/urandom | tr -d ' \n'
}

# Every key and name of this run carries this id.
run="$(date -u +%Y%m%d%H%M%S)-$(random_hex 2)"

echo "TPS demo against ${BASE_URL} (run ${run})"

# ---- 1. Demo users -----------------------------------------------------------------

# create_user <username> <password> <role>: 201 created, or 409 if it exists already.
create_user() {
  call POST /users any "$(jq -n --arg u "$1" --arg p "$2" --arg r "$3" \
    '{username: $u, fullName: ("Demo " + ($r | ascii_downcase)), password: $p, role: $r}')"
  case "${STATUS}" in
    201) ok "User ${1} (${3}) created" ;;
    409) ok "User ${1} (${3}) already exists" ;;
    *) fail "POST /users ${1}: expected HTTP 201 or 409, got ${STATUS}" ;;
  esac
}

if [[ -n "${ADMIN_PASSWORD}" ]]; then
  scenario "1. Demo users: the administrator creates an operator and an auditor"
  login "${ADMIN_USERNAME}" "${ADMIN_PASSWORD}"
  create_user "${OPERATOR_USERNAME}" "${OPERATOR_PASSWORD}" OPERATOR
  create_user "${AUDITOR_USERNAME}" "${AUDITOR_PASSWORD}" AUDITOR
fi

# ---- 2. Accounts -------------------------------------------------------------------

scenario "2. The operator opens two customer accounts and deposits 1000.00 HNL"
login "${OPERATOR_USERNAME}" "${OPERATOR_PASSWORD}"
ok "${OPERATOR_USERNAME} logs in"

# open_account <full name>: registers a holder and opens an HNL savings account for it.
open_account() {
  call POST /account-holders 201 "$(jq -n --arg n "$1" --arg d "DEMO$(random_hex 6)" \
    '{holderType: "PERSON", fullName: $n, documentType: "PASSPORT", documentNumber: ($d | ascii_upcase)}')"
  local holder
  holder="$(field .id)"
  call POST /accounts 201 "$(jq -n --arg h "${holder}" '{holderId: $h, type: "SAVINGS", currency: "HNL"}')"
  ACCOUNT="$(field .id)"
}

open_account "Ana Demo"
ana="${ACCOUNT}"
open_account "Luis Demo"
luis="${ACCOUNT}"
ok "Accounts opened for Ana and Luis"

deposit_key="demo-${run}-deposit"
deposit="$(jq -n --arg a "${ana}" '{accountId: $a, amount: "1000.00", currency: "HNL", description: "Salary"}')"
call POST /deposits 201 "${deposit}" "${deposit_key}"
expect .status COMPLETED "Deposit"
deposit_id="$(field .id)"
ok "Deposit of 1000.00 to Ana: 201 COMPLETED"

# ---- 3. Idempotency -----------------------------------------------------------------

scenario "3. Idempotency: the client retries the deposit (e.g. after a timeout)"
call POST /deposits 201 "${deposit}" "${deposit_key}"
expect .id "${deposit_id}" "Retried deposit"
[[ "$(header Idempotent-Replayed)" == true ]] || fail "The retry has no Idempotent-Replayed: true header"
ok "Same key, same request: the first result again (Idempotent-Replayed: true), no second deposit"

call POST /deposits 422 "$(jq -c '.amount = "9000.00"' <<< "${deposit}")" "${deposit_key}"
expect .code IDEMPOTENCY_KEY_REUSED "Reused key"
ok "Same key, another amount: 422 IDEMPOTENCY_KEY_REUSED"

call GET "/accounts/${ana}/balance" 200
expect .ledgerBalance 1000.00 "Ana's balance"
ok "Ana's balance is 1000.00: the money moved once"

# ---- 4. Transfers -------------------------------------------------------------------

scenario "4. Transfers between the two accounts"
call POST /transfers 201 "$(jq -n --arg s "${ana}" --arg d "${luis}" \
  '{sourceAccountId: $s, destinationAccountId: $d, amount: "300.00", currency: "HNL", description: "Rent share"}')" \
  "demo-${run}-transfer"
expect .status COMPLETED "Transfer"
transfer_id="$(field .id)"
ok "Transfer of 300.00 from Ana to Luis: 201 COMPLETED, debit and credit in one journal entry"

call POST /transfers 422 "$(jq -n --arg s "${ana}" --arg d "${luis}" \
  '{sourceAccountId: $s, destinationAccountId: $d, amount: "5000.00", currency: "HNL"}')" \
  "demo-${run}-transfer-too-much"
expect .code INSUFFICIENT_FUNDS "Transfer above the balance"
rejected_id="$(field .transactionId)"
call GET "/transactions/${rejected_id}" 200
expect .status REJECTED "Refused transfer"
ok "Transfer of 5000.00: 422 INSUFFICIENT_FUNDS, kept as a REJECTED transaction, no money moved"

# ---- 5. Reversals -------------------------------------------------------------------

scenario "5. The transfer was a mistake: the operator reverses it"
call POST "/transactions/${transfer_id}/reversals" 201 '{"reason": "Sent to the wrong account"}' \
  "demo-${run}-reversal"
expect .type REVERSAL "Reversal"
expect .reversedTransactionId "${transfer_id}" "Reversal"
ok "Reversal: a new REVERSAL transaction with the opposite entries; history is never edited"

call POST "/transactions/${transfer_id}/reversals" 422 '{"reason": "Clicked twice"}' "demo-${run}-reversal-again"
expect .code TRANSACTION_ALREADY_REVERSED "Second reversal"
ok "A second reversal: 422 TRANSACTION_ALREADY_REVERSED"

call GET "/accounts/${ana}/balance" 200
expect .ledgerBalance 1000.00 "Ana's balance after the reversal"
ok "Ana's balance is back to 1000.00"

# ---- 6. Payments --------------------------------------------------------------------
# The last digits of the beneficiary's account choose the simulated provider's answer
# (docs/payments.md): 0001 approves, 9001 declines, 9002 answers "pending" first.

payment() {
  jq -n --arg a "${ana}" --arg amount "$1" --arg number "$2" \
    '{sourceAccountId: $a, amount: $amount, currency: "HNL", description: "Invoice",
      beneficiary: {name: "Demo Supplier", accountNumber: $number}}'
}

scenario "6. Payments to beneficiaries outside TPS, through the simulated provider"
call POST /payments 201 "$(payment 200.00 HN00DEMO00000001)" "demo-${run}-payment-approved"
expect .status COMPLETED "Approved payment"
ok "Payment of 200.00: the provider approves it at once, 201 COMPLETED"

call POST /payments 422 "$(payment 100.00 HN00DEMO00009001)" "demo-${run}-payment-declined"
expect .code PAYMENT_DECLINED "Declined payment"
ok "Payment of 100.00: the provider declines it, 422 PAYMENT_DECLINED, its hold released"

call POST /payments 202 "$(payment 150.00 HN00DEMO00009002)" "demo-${run}-payment-pending"
expect .status PENDING "Pending payment"
pending_id="$(field .id)"
ok "Payment of 150.00: the provider has not decided, 202 PENDING, the amount on hold"

QUIET_BEFORE="${QUIET}"
QUIET=1
deadline=$(( SECONDS + SETTLE_SECONDS ))
while true; do
  call GET "/payments/${pending_id}" 200 > /dev/null
  if [[ "$(field .status)" == COMPLETED ]]; then
    break
  fi
  if (( SECONDS >= deadline )); then
    fail "The pending payment was not COMPLETED after ${SETTLE_SECONDS}s (status $(field .status)): is the payment worker running?"
  fi
  sleep 1
done
QUIET="${QUIET_BEFORE}"
call GET "/payments/${pending_id}" 200
ok "The background worker asked the provider again: COMPLETED after $(field .attempts) attempts"

call GET "/accounts/${ana}/balance" 200
expect .ledgerBalance 650.00 "Ana's balance after the payments"
expect .availableBalance 650.00 "Ana's available balance after the payments"
ok "Ana's balance: 1000.00 - 200.00 - 150.00 = 650.00, nothing left on hold"

# ---- 7. Reconciliation ----------------------------------------------------------------
# 9007: the provider pays, but every answer to TPS is lost. Only the provider's daily
# statement tells TPS that the payment was made (docs/reconciliation.md).

scenario "7. A payment whose answer is lost, settled from the provider's statement"
call POST /payments 202 "$(payment 50.00 HN00DEMO00009007)" "demo-${run}-payment-lost"
expect .status PENDING "Payment with a lost answer"
lost_id="$(field .id)"
business_date="$(field .createdAt | cut -c1-10)"
call GET "/accounts/${ana}/balance" 200
expect .availableBalance 600.00 "Available balance while the payment is unknown"
ok "Payment of 50.00 whose answer is lost: 202 PENDING; the money stays on hold, never released while unknown"

call POST /reconciliation/runs 201 "$(jq -n --arg d "${business_date}" '{date: $d}')"
expect .status COMPLETED "Reconciliation run"
reconciliation_run="$(field .id)"
call GET "/reconciliation/runs/${reconciliation_run}/items?outcome=SETTLED_FROM_STATEMENT&size=100" 200
expect "[.content[] | select(.reference == \"${lost_id}\")] | length" 1 "Reconciliation result"
call GET "/payments/${lost_id}" 200
expect .status COMPLETED "Payment settled from the statement"
call GET "/accounts/${ana}/balance" 200
expect .ledgerBalance 600.00 "Ana's balance after reconciliation"
ok "Reconciliation of ${business_date}: the statement shows it paid, so it completes; balance 600.00"

# ---- 8. Audit -----------------------------------------------------------------------

scenario "8. The auditor checks the books and the audit trail"
login "${AUDITOR_USERNAME}" "${AUDITOR_PASSWORD}"
ok "${AUDITOR_USERNAME} logs in"

call GET /ledger/verification 200
expect .consistent true "Ledger verification"
ok "Ledger verification: every journal entry balances and every balance matches its entries"

call GET "/audit-events?size=5" 200
ok "Latest audit events: $(field '[.content[].action] | join(", ")')"

call POST /deposits 403 "$(jq -n --arg a "${ana}" '{accountId: $a, amount: "1.00", currency: "HNL"}')" \
  "demo-${run}-auditor-deposit"
expect .code ACCESS_DENIED "Auditor deposit"
ok "The auditor cannot move money: 403 ACCESS_DENIED (and the attempt is audited)"

echo
echo "${GREEN}${BOLD}Demo finished: every scenario behaved as expected.${RESET}"
