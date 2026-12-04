#!/usr/bin/env bash
# =============================================================================
# Security scan (OWASP ZAP): attack the running application through its own API
# description, the way an outside scanner would.
#
# ZAP reads the OpenAPI document (/v3/api-docs), calls every operation it describes,
# first passively (looking at headers, cookies, error pages, what the responses leak)
# and then actively (injection, path traversal, and the rest of its attack rules).
# It calls them as an operator: this script creates one and hands ZAP its token, so the
# scan reaches the operations behind authentication, not only the 401 in front of them.
#
# The job fails on any High risk alert. Medium, Low and Informational alerts are listed
# in the run summary and the reports, for a person to read; the ones accepted on
# purpose are explained in docs/security.md.
#
# Usage, from the repository root (needs curl, jq and Docker), with the stack running:
#   docker compose --profile app up --build --wait
#   bash .github/scripts/zap-api-scan.sh
# Reports: zap-reports/ (HTML, JSON, Markdown). Settings (environment variables):
#   BASE_URL (http://localhost:8080), ADMIN_USERNAME (admin),
#   ADMIN_PASSWORD (admin-local-password), ZAP_IMAGE (the pinned image below),
#   SCAN_MINUTES (15: the longest the active scan may take).
# It never prints the token.
# =============================================================================
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
API="${BASE_URL}/api/v1"
ADMIN_USERNAME="${ADMIN_USERNAME:-admin}"
ADMIN_PASSWORD="${ADMIN_PASSWORD:-admin-local-password}"
# Pinned by digest, like the third-party actions. Dependabot does not see images named
# in scripts: update the version and the digest together, by hand (docs/testing.md).
ZAP_IMAGE="${ZAP_IMAGE:-zaproxy/zap-stable:2.17.1@sha256:d0fa70b1d435b883ed66ab97f8b50a5406dc75e9fbaeef80a8884293c8f9437c}"
SCAN_MINUTES="${SCAN_MINUTES:-15}"
REPORTS="zap-reports"

for tool in curl jq docker; do
  command -v "${tool}" > /dev/null || { echo "::error title=ZAP scan::${tool} is required"; exit 1; }
done

# post <path under /api/v1> <JSON body> [token] -> the response body; fails unless 2xx.
post() {
  local args=(--silent --show-error --fail-with-body --max-time 30
              --header 'Content-Type: application/json' --data "$2")
  if [[ -n "${3:-}" ]]; then
    args+=(--header "Authorization: Bearer $3")
  fi
  curl "${args[@]}" "${API}$1"
}

login() {
  post /auth/tokens "$(jq -n --arg u "$1" --arg p "$2" '{username: $u, password: $p}')" | jq -r .accessToken
}

# ---- An operator for ZAP ---------------------------------------------------------

run_id="$(od -An -N4 -tx1 /dev/urandom | tr -d ' \n')"
admin_token="$(login "${ADMIN_USERNAME}" "${ADMIN_PASSWORD}")"
echo "::add-mask::${admin_token}"
operator="zap-operator-${run_id}"
operator_password="zap-${run_id}-$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')"
echo "::add-mask::${operator_password}"
post /users "$(jq -n --arg u "${operator}" --arg p "${operator_password}" \
  '{username: $u, fullName: "ZAP Scan Operator", password: $p, role: "OPERATOR"}')" "${admin_token}" > /dev/null
token="$(login "${operator}" "${operator_password}")"
# GitHub replaces a masked value with *** wherever it would appear in the log.
echo "::add-mask::${token}"
echo "Scanning as ${operator} (OPERATOR)."

# ---- The scan ----------------------------------------------------------------------

# ZAP runs as the user zap (uid 1000) and writes its reports to the mounted folder.
mkdir -p "${REPORTS}"
chmod a+rwx "${REPORTS}"

# ZAP_AUTH_HEADER_VALUE: ZAP adds "Authorization: <value>" to every request it sends,
# its attacks included. Given as an environment variable, not an argument, so the token
# does not show up in the process list.
# -I: warnings do not fail the scan (this script decides, from the JSON report, below).
set +e
ZAP_AUTH_HEADER_VALUE="Bearer ${token}" docker run --rm --network host \
  --env ZAP_AUTH_HEADER_VALUE \
  --volume "${PWD}/${REPORTS}:/zap/wrk:rw" \
  "${ZAP_IMAGE}" zap-api-scan.py \
    -t "${BASE_URL}/v3/api-docs" -f openapi \
    -r zap-report.html -J zap-report.json -w zap-report.md \
    -I \
    -z "-config scanner.maxScanDurationInMins=${SCAN_MINUTES}"
zap_status=$?
set -e

report="${REPORTS}/zap-report.json"
if [[ ! -s "${report}" ]]; then
  echo "::error title=ZAP scan::ZAP ended with status ${zap_status} and wrote no report"
  exit 1
fi

# ---- The result ----------------------------------------------------------------------

# One line per alert: risk, name, how many places it was found.
alerts="$(jq -r '[.site[]?.alerts[]?] | sort_by(-(.riskcode | tonumber))
  | .[] | "| \(.riskdesc | split(" ")[0]) | \(.name) | \(.count) |"' "${report}")"
high="$(jq '[.site[]?.alerts[]? | select(.riskcode == "3")] | length' "${report}")"

summary="$(
  echo "## Security scan (OWASP ZAP)"
  echo
  if (( high > 0 )); then
    echo "❌ ${high} High risk alert(s). The job fails: read the report."
  else
    echo "✅ No High risk alerts."
  fi
  echo
  if [[ -n "${alerts}" ]]; then
    echo "| Risk | Alert | Instances |"
    echo "|---|---|---:|"
    echo "${alerts}"
  else
    echo "ZAP raised no alerts."
  fi
  echo
  echo "Full reports: the zap-reports artifact of this run (HTML, JSON, Markdown)."
)"
echo "${summary}"
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  echo "${summary}" >> "${GITHUB_STEP_SUMMARY}"
fi

if (( high > 0 )); then
  echo "::error title=ZAP scan::${high} High risk alert(s)"
  exit 1
fi
