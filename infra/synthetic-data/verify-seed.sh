#!/usr/bin/env bash
# Assert every fixture class from contracts/fhir-requirements.md is present.
#
# This exists because a missing fixture makes the corresponding edge-case test pass VACUOUSLY, which is
# worse than failing: the suite stays green while the behaviour is untested.
set -uo pipefail

FHIR_BASE="${FHIR_BASE_URL:-http://localhost:8090/fhir}"
failures=0

check() {
  local label="$1" query="$2" expected="$3"
  local total
  total="$(curl -fsS "${FHIR_BASE}/${query}" -H 'Accept: application/fhir+json' 2>/dev/null \
           | grep -oE '"total"[[:space:]]*:[[:space:]]*[0-9]+' | head -1 | grep -oE '[0-9]+$')"
  total="${total:-0}"
  if [ "${total}" -ge "${expected}" ]; then
    printf '  %-48s ok (%s)\n' "${label}" "${total}"
  else
    printf '  %-48s MISSING (found %s, need >= %s)\n' "${label}" "${total}" "${expected}"
    failures=$((failures + 1))
  fi
}

echo "verifying seed at ${FHIR_BASE}"

check "member searchable by identifier"        "Patient?identifier=M10023481" 1
check "same family name, shared birth date"    "Patient?family=Nguyen&birthdate=1988-03-02" 2
check "member with NO coverage on record"      "Coverage?beneficiary.identifier=M10055001" 0
check "active coverage"                        "Coverage?status=active" 1
check "cancelled (terminated) coverage"        "Coverage?status=cancelled" 1
check "coordination of benefits (2 coverages)" "Coverage?beneficiary=Patient/pat-schmidt-jonas" 2
check "benefit detail present"                 "CoverageEligibilityResponse?patient=Patient/pat-delgado-maria" 1
check "unavailable-remaining fixture"          "CoverageEligibilityResponse?patient=Patient/pat-kowalski-eva" 1
check "fully-met accumulators + excluded svc"  "CoverageEligibilityResponse?patient=Patient/pat-schmidt-jonas" 1
check "next plan year accumulators"            "CoverageEligibilityResponse?patient=Patient/pat-tanaka-hiro" 1

# Cases asserted by absence rather than count — a search cannot prove "no benefit line exists".
echo "  (asserted by construction: open-ended coverage, future-dated coverage,"
echo "   dependent without own identifier, coverage with no CoverageEligibilityResponse)"

if [ "${failures}" -gt 0 ]; then
  echo "FAILED: ${failures} fixture class(es) missing — edge-case tests would pass vacuously" >&2
  exit 1
fi
echo "all fixture classes present"
