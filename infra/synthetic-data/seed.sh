#!/usr/bin/env bash
# Load synthetic FHIR fixtures into the local HAPI server.
#
# Idempotent: every entry uses PUT with a fixed logical id, so re-running overwrites rather than
# duplicating. Bundles load in order — coverages reference patients, benefits reference coverages.
#
# SYNTHETIC DATA ONLY. Never point this at a server holding real member information.
set -euo pipefail

FHIR_BASE="${FHIR_BASE_URL:-http://localhost:8090/fhir}"
SEED_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/seed"

echo "seeding ${FHIR_BASE}"

# The container is healthy well before the JPA schema finishes; failing here with a clear message
# beats a confusing 500 from the first transaction.
for _ in $(seq 1 60); do
  if curl -fsS "${FHIR_BASE}/metadata" > /dev/null 2>&1; then break; fi
  sleep 2
done
curl -fsS "${FHIR_BASE}/metadata" > /dev/null || { echo "ERROR: ${FHIR_BASE} not reachable" >&2; exit 1; }

for bundle in "${SEED_DIR}"/*.json; do
  name="$(basename "${bundle}")"
  printf '  %-28s ' "${name}"
  response="$(curl -fsS -X POST "${FHIR_BASE}" \
      -H 'Content-Type: application/fhir+json' \
      --data-binary "@${bundle}")" || { echo "FAILED"; echo "${response:-}" >&2; exit 1; }

  # A transaction Bundle returns 200 even when individual entries fail, so inspect entry statuses.
  if echo "${response}" | grep -qE '"status"\s*:\s*"(4[0-9]{2}|5[0-9]{2})'; then
    echo "FAILED (entry-level error)"
    echo "${response}" >&2
    exit 1
  fi
  echo "ok"
done

echo "seed complete — run infra/synthetic-data/verify-seed.sh to confirm coverage of edge cases"
