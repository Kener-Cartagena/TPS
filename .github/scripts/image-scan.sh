#!/usr/bin/env bash
# =============================================================================
# Image scan: looks for known vulnerabilities in a Docker image with Trivy, and FAILS
# on a CRITICAL one that already has a fix (updating the base image or the library
# fixes it). One without a fix yet is listed, not failed: nothing can be done about it
# in this repository today.
#
# Trivy lists every package in the image, the Alpine ones and the Java libraries inside
# the application jar, and looks each up in its vulnerability database. It runs as a
# container that reads the image from the local Docker (the socket).
#
# Used by the Image scan job of backend-ci.yml (every pull request) and by release.yml
# (the image about to be published). Writes, in the output directory:
#   trivy.json   every finding, every severity
#   trivy.sarif  the same, for GitHub's Security tab (Code scanning)
# and a table of the findings to the run summary on GitHub.
#
# Usage: bash .github/scripts/image-scan.sh <image> [output directory, default trivy]
# Needs docker and jq. TRIVY_IMAGE chooses the Trivy version (pinned below).
# =============================================================================
set -euo pipefail

IMAGE="${1:?usage: image-scan.sh <image> [output directory]}"
OUT="${2:-trivy}"
# Pinned by digest, like the third-party actions: a tag can move, a digest cannot.
TRIVY_IMAGE="${TRIVY_IMAGE:-aquasec/trivy:0.77.0@sha256:6c905f47039ccead7e05e9c452b9a880e02d5a410d7eb6b70fa71fd9f7f54a36}"
SUMMARY="${GITHUB_STEP_SUMMARY:-/dev/null}"

mkdir -p "${OUT}"
out_dir="$(cd "${OUT}" && pwd)"

# One scan, every severity, as JSON; then the same findings as SARIF.
docker run --rm \
  --volume /var/run/docker.sock:/var/run/docker.sock \
  --volume "${out_dir}:/out" \
  "${TRIVY_IMAGE}" image --format json --output /out/trivy.json "${IMAGE}"
docker run --rm --volume "${out_dir}:/out" \
  "${TRIVY_IMAGE}" convert --format sarif --output /out/trivy.sarif /out/trivy.json

report="${out_dir}/trivy.json"
vulnerabilities='[.Results[]?.Vulnerabilities[]?]'
count() { jq "${vulnerabilities} | map(select($1)) | length" "${report}"; }
fixable_critical="$(count '.Severity == "CRITICAL" and (.FixedVersion // "") != ""')"

{
  echo "## Image scan (Trivy)"
  echo
  echo "Image: \`${IMAGE}\`"
  echo
  echo "| Severity | Vulnerabilities | With a fix |"
  echo "|---|---:|---:|"
  for severity in CRITICAL HIGH MEDIUM LOW UNKNOWN; do
    echo "| ${severity} | $(count ".Severity == \"${severity}\"") |" \
      "$(count ".Severity == \"${severity}\" and (.FixedVersion // \"\") != \"\"") |"
  done
  echo
  if (( fixable_critical > 0 )); then
    echo "❌ CRITICAL vulnerabilities with a fix available:"
    echo
    jq -r "${vulnerabilities}"' | map(select(.Severity == "CRITICAL" and (.FixedVersion // "") != ""))
      | .[] | "- \(.VulnerabilityID) in \(.PkgName) \(.InstalledVersion), fixed in \(.FixedVersion)"' \
      "${report}"
  else
    echo "✅ No CRITICAL vulnerability with a fix available. Details: Security tab, Code scanning."
  fi
} | tee -a "${SUMMARY}"

if (( fixable_critical > 0 )); then
  echo "::error title=Image scan::${fixable_critical} CRITICAL vulnerabilities with a fix available"
  exit 1
fi
