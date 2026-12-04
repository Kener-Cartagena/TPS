#!/usr/bin/env bash
# =============================================================================
# Smoke test: a running TPS (the production image) is healthy and does its main job.
#
# The test suite runs the code inside a test JVM, with the test configuration. This
# script checks what is actually running: the Docker image with the prod profile, its
# required environment variables, the Flyway migrations, the first administrator, the
# background payment worker and the payment provider reached over HTTP. It runs in two
# places:
#   - the Smoke test CI job, against the image just built, started with Docker Compose;
#   - the deployment workflow (deploy.yml), against the public demo after every deploy.
#
# It checks, through the public API, the way a client would:
#   1. /actuator/health/readiness is UP (application + database), and /actuator/health
#      shows nothing but its status;
#      with EXPECTED_VERSION, it waits until /actuator/info reports that version (after
#      a deploy, the previous version answers until the platform switches over);
#   2. over https: the links TPS builds use https too (the platform's proxy is trusted,
#      ADR 0013), so Swagger UI works;
#   3. every scenario of the demo (scripts/demo.sh) behaves as expected: deposits,
#      idempotency, transfers, reversals, payments, reconciliation and audit.
#
# Usage, from the repository root (needs curl and jq; GitHub runners have both):
#   docker compose --profile app up --build --wait
#   bash .github/scripts/smoke-test.sh
#   docker compose --profile app down --volumes      # throw the test data away
# Settings (environment variables):
#   BASE_URL (http://localhost:8080), WAIT_SECONDS (120), EXPECTED_VERSION (unset: not
#   checked), and the users of scripts/demo.sh (ADMIN_PASSWORD, ...).
# It never prints a token or a password.
# =============================================================================
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
WAIT_SECONDS="${WAIT_SECONDS:-120}"
EXPECTED_VERSION="${EXPECTED_VERSION:-}"
DEMO_SCRIPT="$(dirname "$0")/../../scripts/demo.sh"

for tool in curl jq; do
  command -v "${tool}" > /dev/null || { echo "::error title=Smoke test::${tool} is required"; exit 1; }
done

# The checks that passed, the ones of the demo included (it appends to this file).
export DEMO_CHECKS
DEMO_CHECKS="$(mktemp)"
failure=""

pass() {
  echo "✔ $*"
  echo "$*" >> "${DEMO_CHECKS}"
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
  if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
    {
      echo "## Smoke test"
      echo
      echo "Target: ${BASE_URL}"
      echo
      if (( result == 0 )); then
        echo "✅ TPS is healthy and every demo scenario passed."
      else
        echo "❌ ${failure:-A demo scenario failed: see the job log.}"
      fi
      echo
      sed 's/^/- ✔ /' "${DEMO_CHECKS}"
    } >> "${GITHUB_STEP_SUMMARY}"
  fi
  rm -f "${DEMO_CHECKS}"
}
trap finish EXIT

# ---- 1. The application is ready (and, with EXPECTED_VERSION, is that version) -------
# After a deploy, the previous version keeps answering until the platform switches
# traffic to the new one: wait for the new version, not just for any answer.

running_version() {
  curl --silent --fail --max-time 10 "${BASE_URL}/actuator/info" | jq -r '.build.version // empty' 2> /dev/null || true
}

echo "Waiting up to ${WAIT_SECONDS}s for ${BASE_URL}/actuator/health/readiness${EXPECTED_VERSION:+ to report version ${EXPECTED_VERSION}} ..."
deadline=$(( SECONDS + WAIT_SECONDS ))
until health="$(curl --silent --fail --max-time 10 "${BASE_URL}/actuator/health/readiness")" \
    && [[ "${health}" == *'"status":"UP"'* ]] \
    && [[ -z "${EXPECTED_VERSION}" || "$(running_version)" == "${EXPECTED_VERSION}" ]]; do
  if (( SECONDS >= deadline )); then
    fail "Not ready${EXPECTED_VERSION:+ with version ${EXPECTED_VERSION}} after ${WAIT_SECONDS}s (version running: $(running_version))"
  fi
  sleep 5
done
pass "Ready: application started with the prod profile, database reachable"
if [[ -n "${EXPECTED_VERSION}" ]]; then
  pass "Version ${EXPECTED_VERSION} is running"
fi

# The production profile hides what the application is made of (database, disk, paths):
# health says UP or DOWN, and names its probe groups (liveness, readiness), nothing more.
health="$(curl --silent --fail --max-time 10 "${BASE_URL}/actuator/health")"
if [[ "$(jq -c 'del(.status, .groups)' <<< "${health}")" != "{}" ]]; then
  echo "Health: ${health}"
  fail "/actuator/health shows details in production"
fi
pass "Health shows no details"

# ---- 2. Behind the platform's proxy, links stay https ------------------------------

if [[ "${BASE_URL}" == https://* ]]; then
  server="$(curl --silent --fail --max-time 10 "${BASE_URL}/v3/api-docs" | jq -r '.servers[0].url')"
  if [[ "${server}" != https://* ]]; then
    fail "TPS believes it is called at ${server}: are forwarded headers trusted (SERVER_FORWARD_HEADERS_STRATEGY=native)?"
  fi
  pass "TPS sees the https address clients call (${server}): Swagger UI works"
fi

# ---- 3. The demo scenarios ------------------------------------------------------

echo "Running the demo scenarios (scripts/demo.sh) ..."
QUIET="${QUIET-1}" bash "${DEMO_SCRIPT}" || fail "A demo scenario failed: see the log above."

echo "Smoke test passed."
