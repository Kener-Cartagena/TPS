#!/usr/bin/env bash
# =============================================================================
# Smoke test: the production image starts and does its main job.
#
# The test suite runs the code inside a test JVM, with the test configuration. This
# script checks what is actually deployed: the Docker image with the prod profile, its
# required environment variables, the Flyway migrations on an empty database, the
# first administrator, the background payment worker, and the payment provider reached
# over HTTP. It uses the public API the way a client would:
#
#   1. waits until /actuator/health/readiness is UP (application + database), and
#      /actuator/health shows nothing but its status;
#   2. the administrator logs in and creates an operator, who logs in;
#   3. the operator opens an account and deposits 1000.00 HNL;
#   4. pays 400.00; the provider approves at once            -> 201 COMPLETED;
#   5. pays 100.00; the provider answers "pending" first     -> 202 PENDING, and the
#      background worker completes it a moment later;
#   6. the ledger balance and the available balance are both 500.00;
#   7. pays 50.00; the provider pays but its answer is lost  -> 202 PENDING, money on
#      hold; the operator reconciles the day with the provider's statement, which
#      shows it paid: the payment completes, and the balance is 450.00.
#
# Every name it creates is random, so it can run again against the same database.
# It never prints a token or a password.
#
# Usage, from the repository root (needs curl and jq; GitHub runners have both):
#   docker compose --profile app up --build --wait
#   bash .github/scripts/smoke-test.sh
#   docker compose --profile app down --volumes      # throw the test data away
# Settings (environment variables, defaults = the local values of docker-compose.yml):
#   BASE_URL (http://localhost:8080), ADMIN_USERNAME (admin),
#   ADMIN_PASSWORD (admin-local-password), WAIT_SECONDS (120).
# =============================================================================
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
API="${BASE_URL}/api/v1"
ADMIN_USERNAME="${ADMIN_USERNAME:-admin}"
ADMIN_PASSWORD="${ADMIN_PASSWORD:-admin-local-password}"
WAIT_SECONDS="${WAIT_SECONDS:-120}"
# How long the background worker may take to complete the pending payment.
SETTLE_SECONDS=30

for tool in curl jq; do
  command -v "${tool}" > /dev/null || { echo "::error title=Smoke test::${tool} is required"; exit 1; }
done

body_file="$(mktemp)"
checks=()
failure=""

# ---- Reporting ---------------------------------------------------------------

pass() {
  echo "✔ $*"
  checks+=("$*")
}

fail() {
  failure="$*"
  echo "::error title=Smoke test::$*"
  exit 1
}

# On exit, success or failure: the result and every check that passed, in the run
# summary on GitHub (the variable is not set locally).
finish() {
  local result=$?
  rm -f "${body_file}"
  if [[ -z "${GITHUB_STEP_SUMMARY:-}" ]]; then
    return
  fi
  {
    echo "## Smoke test"
    echo
    if (( result == 0 )); then
      echo "✅ The production image started and passed every check."
    else
      echo "❌ ${failure:-Failed: see the job log.}"
    fi
    echo
    for check in "${checks[@]}"; do
      echo "- ✔ ${check}"
    done
  } >> "${GITHUB_STEP_SUMMARY}"
}
trap finish EXIT

# ---- HTTP --------------------------------------------------------------------

TOKEN=""

# call <method> <path under /api/v1> <expected status> [JSON body] [Idempotency-Key]
# Sends the request with TOKEN (when set) and fails unless the status is the expected
# one. The response body is left in BODY.
call() {
  local method="$1" path="$2" expected="$3" data="${4:-}" key="${5:-}"
  local args=(--silent --show-error --max-time 30 --request "${method}"
              --output "${body_file}" --write-out '%{http_code}'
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

  local status
  if ! status="$(curl "${args[@]}" "${API}${path}")"; then
    fail "${method} ${path}: no response from ${BASE_URL}"
  fi
  BODY="$(cat "${body_file}")"
  if [[ "${status}" != "${expected}" ]]; then
    echo "Response body: ${BODY}"
    fail "${method} ${path}: expected HTTP ${expected}, got ${status}"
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
    echo "Response body: ${BODY}"
    fail "$3: expected $1 = $2, got ${actual}"
  fi
}

login() {
  TOKEN=""
  call POST /auth/tokens 200 "$(jq -n --arg u "$1" --arg p "$2" '{username: $u, password: $p}')"
  TOKEN="$(field .accessToken)"
}

# A random value, so every run creates new users, holders and keys.
random_hex() {
  od -An -N"$1" -tx1 /dev/urandom | tr -d ' \n'
}

run_id="$(random_hex 4)"

# ---- 1. The application is ready ----------------------------------------------

echo "Waiting up to ${WAIT_SECONDS}s for ${BASE_URL}/actuator/health/readiness ..."
deadline=$(( SECONDS + WAIT_SECONDS ))
until health="$(curl --silent --fail --max-time 5 "${BASE_URL}/actuator/health/readiness")" \
    && [[ "${health}" == *'"status":"UP"'* ]]; do
  if (( SECONDS >= deadline )); then
    fail "/actuator/health/readiness was not UP after ${WAIT_SECONDS}s"
  fi
  sleep 2
done
pass "Ready: application started with the prod profile, database reachable"

# The production profile hides what the application is made of (database, disk, paths):
# health says UP or DOWN, and names its probe groups (liveness, readiness), nothing more.
health="$(curl --silent --fail --max-time 5 "${BASE_URL}/actuator/health")"
if [[ "$(jq -c 'del(.status, .groups)' <<< "${health}")" != "{}" ]]; then
  echo "Health: ${health}"
  fail "/actuator/health shows details in production"
fi
pass "Health shows no details"

# ---- 2. Users ----------------------------------------------------------------------

login "${ADMIN_USERNAME}" "${ADMIN_PASSWORD}"
pass "The first administrator logs in"

operator="smoke-operator-${run_id}"
operator_password="smoke-${run_id}-$(random_hex 8)"
call POST /users 201 "$(jq -n --arg u "${operator}" --arg p "${operator_password}" \
  '{username: $u, fullName: "Smoke Test Operator", password: $p, role: "OPERATOR"}')"
login "${operator}" "${operator_password}"
pass "The administrator creates an operator, who logs in"

# ---- 3. An account with money ------------------------------------------------------

call POST /account-holders 201 "$(jq -n --arg d "SMOKE${run_id^^}" \
  '{holderType: "PERSON", fullName: "Smoke Test Customer", documentType: "PASSPORT", documentNumber: $d}')"
holder_id="$(field .id)"
call POST /accounts 201 "$(jq -n --arg h "${holder_id}" '{holderId: $h, type: "SAVINGS", currency: "HNL"}')"
account_id="$(field .id)"
pass "The operator opens an HNL account"

call POST /deposits 201 "$(jq -n --arg a "${account_id}" \
  '{accountId: $a, amount: "1000.00", currency: "HNL", description: "Smoke test deposit"}')" \
  "smoke-deposit-${run_id}"
expect .status COMPLETED "Deposit"
pass "Deposit of 1000.00: COMPLETED"

# ---- 4 and 5. Payments through the provider ------------------------------------
# The last digits of the beneficiary account choose the simulator's answer
# (docs/payments.md): 0001 approves at once, 9002 answers "pending" first.

payment() {
  jq -n --arg a "${account_id}" --arg amount "$1" --arg number "$2" \
    '{sourceAccountId: $a, amount: $amount, currency: "HNL", description: "Smoke test payment",
      beneficiary: {name: "Smoke Test Beneficiary", accountNumber: $number}}'
}

call POST /payments 201 "$(payment 400.00 HN00SMOKE0000001)" "smoke-payment-${run_id}-1"
expect .status COMPLETED "Approved payment"
expect '.journalEntryId != null' true "Approved payment"
pass "Payment of 400.00 approved by the provider at once: 201 COMPLETED"

call POST /payments 202 "$(payment 100.00 HN00SMOKE0009002)" "smoke-payment-${run_id}-2"
expect .status PENDING "Pending payment"
pending_id="$(field .id)"
pass "Payment of 100.00 the provider has not decided yet: 202 PENDING"

deadline=$(( SECONDS + SETTLE_SECONDS ))
while true; do
  call GET "/payments/${pending_id}" 200
  if [[ "$(field .status)" == COMPLETED ]]; then
    break
  fi
  if (( SECONDS >= deadline )); then
    echo "Response body: ${BODY}"
    fail "The pending payment was not COMPLETED after ${SETTLE_SECONDS}s (status $(field .status)): is the payment worker running?"
  fi
  sleep 1
done
pass "The background worker asks the provider again and completes it ($(field .attempts) attempts)"

# ---- 6. The money adds up ---------------------------------------------------------

call GET "/accounts/${account_id}/balance" 200
expect .ledgerBalance 500.00 "Balance"
expect .availableBalance 500.00 "Balance"
pass "Balance 500.00: ledger and available, nothing left on hold"

# ---- 7. Reconciliation with the provider's statement ----------------------------
# 9007: the provider pays, but every answer is lost (504). Only its daily statement
# tells TPS that the payment was made (docs/reconciliation.md).

call POST /payments 202 "$(payment 50.00 HN00SMOKE0009007)" "smoke-payment-${run_id}-3"
expect .status PENDING "Payment with a lost answer"
lost_id="$(field .id)"
business_date="$(field .createdAt | cut -c1-10)"
call GET "/accounts/${account_id}/balance" 200
expect .availableBalance 450.00 "Balance while the payment is unknown"
pass "Payment of 50.00 whose answer is lost: 202 PENDING, money on hold"

call POST /reconciliation/runs 201 "$(jq -n --arg d "${business_date}" '{date: $d}')"
expect .status COMPLETED "Reconciliation run"
run_id_reconciliation="$(field .id)"
call GET "/reconciliation/runs/${run_id_reconciliation}/items?outcome=SETTLED_FROM_STATEMENT&size=100" 200
expect "[.content[] | select(.reference == \"${lost_id}\")] | length" 1 "Reconciliation result"
call GET "/payments/${lost_id}" 200
expect .status COMPLETED "Payment settled from the statement"
call GET "/accounts/${account_id}/balance" 200
expect .ledgerBalance 450.00 "Balance after reconciliation"
expect .availableBalance 450.00 "Balance after reconciliation"
pass "Reconciliation of ${business_date}: the statement shows it paid, so it completes; balance 450.00"

echo "Smoke test passed."
