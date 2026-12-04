#!/usr/bin/env bash
# =============================================================================
# Mutation testing summary: reads PIT's XML report and prints a Markdown table, one
# row per class, for the run summary.
#
# PIT changes the code in small ways (a < becomes <=, a condition is negated, a return
# value is replaced) and runs the unit tests against each change, a "mutant". A test
# that fails "kills" the mutant: the tests noticed. A mutant that SURVIVED is a change
# no test noticed; NO_COVERAGE means no unit test even runs that line. The mutation
# score is the share of mutants detected. It is reported, not enforced (ADR 0012).
#
# Usage, from backend/, after
#   ./mvnw test-compile org.pitest:pitest-maven:mutationCoverage
# run: bash ../.github/scripts/pit-summary.sh [target/pit-reports/mutations.xml]
# =============================================================================
set -euo pipefail

report="${1:-target/pit-reports/mutations.xml}"
if [[ ! -s "${report}" ]]; then
  echo "::error title=Mutation testing::no PIT report at ${report}"
  exit 1
fi

# One "class status detected" line per mutant (PIT writes one mutant per line).
mutants="$(sed -n "s/.*detected='\([a-z]*\)' status='\([A-Z_]*\)'.*<mutatedClass>\([^<]*\)<\/mutatedClass>.*/\3 \2 \1/p" \
  "${report}")"

echo "## Mutation testing (PIT)"
echo
awk '{ total++; if ($3 == "true") detected++; if ($2 == "SURVIVED") survived++; if ($2 == "NO_COVERAGE") uncovered++ }
  END { printf "Mutation score: **%d %%** (%d of %d mutants detected; %d survived, %d without coverage).\n",
          total ? 100 * detected / total : 0, detected, total, survived, uncovered }' <<< "${mutants}"
echo
echo "| Class | Mutants | Detected | Survived | No coverage | Score |"
echo "|---|---:|---:|---:|---:|---:|"
awk '{ t[$1]++; if ($3 == "true") d[$1]++; if ($2 == "SURVIVED") s[$1]++; if ($2 == "NO_COVERAGE") n[$1]++ }
  END { for (c in t) { name = c; sub(/^io\.github\.kenercartagena\.tps\./, "", name)
          printf "| %s | %d | %d | %d | %d | %d %% |\n", name, t[c], d[c], s[c], n[c], 100 * d[c] / t[c] } }' \
  <<< "${mutants}" | sort
echo
echo "Which mutants survived, line by line: the pit-report artifact of this run (index.html)."
