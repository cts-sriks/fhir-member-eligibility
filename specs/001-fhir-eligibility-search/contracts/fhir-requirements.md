# FHIR Server Requirements

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md) | **Index**: [README.md](./README.md)

What this feature requires of the eligibility repository. This is a **consumed** contract — the server
is upstream, so these are assertions we make about it, not an interface we expose.

**Version**: FHIR **R4 (4.0.1)**. A server advertising a different `fhirVersion` fails startup.

## Startup assertion, not a runtime surprise

The capability statement is fetched at boot and again in CI. **An unmet requirement fails fast at
startup** rather than surfacing as a null halfway through a rep's inquiry on a live call. The failure
message names the missing capability.

## Required resources and search parameters

| Resource | Interactions | Required search parameters |
|---|---|---|
| `Patient` | `read`, `search-type` | `identifier`, `family`, `given`, `birthdate` |
| `Coverage` | `read`, `search-type` | `beneficiary`, `status`, `payor` |
| `CoverageEligibilityResponse` | `read`, `search-type` | `patient`, `request`, `identifier` |
| `Organization` | `read` | — |
| `InsurancePlan` | `read` | — |

**No write interaction is required or used.** The HAPI client is constructed without `create`, `update`,
or `delete`, so the read-only guarantee (FR-018) holds even if the server would permit writes.

## Required elements

Elements the mappers depend on. A missing element is a mapping failure, reported as an error rather than
coerced into a default — a defaulted coverage period would produce a confidently wrong determination.

**`Patient`** — `identifier`, `name.family`, `name.given`, `birthDate`. (`gender` optional; used only to
disambiguate same-name candidates.)

**`Coverage`** — `status`, `beneficiary`, `payor`, `period.start`. Optional: `period.end` (absent means
open-ended, not expired — conflating those is an FR-004 defect), `class` (plan/group identification),
`subscriber`, `relationship`, `order` (absent defaults to precedence 1), `network`.

**`CoverageEligibilityResponse`** — `status`, `patient`, `insurance.coverage`, and
`insurance.item.benefit` with `benefit.type`. Optional per benefit line: `allowedMoney`, `usedMoney`,
`item.authorizationRequired`, `item.network`, `item.excluded`.

### Accumulator mapping

`allowedMoney` / `usedMoney` on a `benefit` entry is the accumulator mechanism. Both are optional in
FHIR, and that optionality is load-bearing for us:

| Present | Mapped to |
|---|---|
| `allowedMoney` and `usedMoney`, same currency | `remaining` derived; `provenance: DERIVED` |
| Only one, or currencies differ | `remaining` = `{"available": false}` — **never zero** (FR-024) |
| Neither | Accumulator omitted entirely |

`item.excluded = true` maps to `covered: NOT_COVERED`, which is distinct from benefit detail being
unavailable (FR-025).

## Behavioral requirements

| Requirement | Why |
|---|---|
| `meta.lastUpdated` on returned resources | Sourcing `coverageAsOf` (FR-005) |
| Stable logical IDs | `SourceRecordRef.resourceId` must remain resolvable for audit retrieval |
| `meta.versionId` when supported | Lets a citation pin the exact version read |
| Distinguish empty result from error | An empty `Bundle` is `NO_MEMBER_MATCH`; a 5xx is `SOURCE_UNAVAILABLE`. Conflating them reports "no such member" during an outage |
| Respond within the configured timeout | Default 3s for search, 5s for benefit read; exceeding it is FR-036, not a retry-forever |

## Client configuration

| Setting | Value | Rationale |
|---|---|---|
| Connect / read timeout | 2s / 3s (search), 5s (benefit) | Serves SC-001 and SC-003 |
| Retries | Max 2, exponential backoff, idempotent reads only | FR-037 — bounded, each recorded |
| Auth | Service credentials from environment or secret manager | Constitution Operational Constraints |
| Write capability | **Not constructed** | FR-018 structurally |
| Validation | Reject resources failing structural validation | Malformed data must not become a determination |

## Development and test environment

A containerized HAPI FHIR R4 server seeded with **synthetic** members — see
[quickstart.md](../quickstart.md). This is what makes the PHI posture cheap to hold: no real member data
is needed to build or verify any part of this feature (see [research.md](../research.md) item 4).

Seed data must cover the [spec.md](../spec.md) edge cases, because these are the paths most likely to be
wrong and least likely to be exercised by a happy-path fixture:

- Active, terminated, not-yet-effective, and open-ended coverage
- Same family name with different birth dates
- A member with no coverage record, and a member with two concurrent coverages
- Deductible partially met, fully met, and out-of-pocket maximum reached
- A benefit line with `allowedMoney` but no `usedMoney` (the unavailable-remaining case)
- An excluded service, and a service with no benefit line at all
- A dependent with no identifier of their own
- Accumulators in the current and next plan year

## Deferred: federation

Cross-payer federation to external endpoints is out of scope for v1 (spec Assumptions). The
`EligibilityRepository` port is nonetheless kept source-agnostic, so federation becomes a second adapter
rather than a rewrite. Doing it now would be speculative under Principle I; making it impossible would
be careless.
