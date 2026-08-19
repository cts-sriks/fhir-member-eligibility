# Data Model: FHIR Member Eligibility Search

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md) | **Research**: [research.md](./research.md)

Domain types live in `com.example.eligibility.domain.model` and carry **no** framework, HAPI, or
Anthropic dependency — enforced by ArchUnit. FHIR optionality is resolved in the `fhir` adapter, so
domain types are non-null by default and absence is explicit.

Two conventions apply throughout and are load-bearing rather than stylistic:

- **Absence is a value, not a null.** Every monetary and accumulator field is an `Optional`-bearing
  wrapper that distinguishes *recorded as zero* from *not recorded*. FR-024 forbids rendering an
  unavailable amount as zero, and a nullable `BigDecimal` makes that failure one careless line away.
- **A determination cannot exist without its supporting references.** The constructor rejects an empty
  reference set. This is what makes SC-007 (zero unsupported determinations) structural rather than
  aspirational.

---

## Entity overview

```text
Rep ──authorized for──▶ Payer ◀──payor── Coverage ──beneficiary──▶ Member
 │                                          │
 │                                          ├── Accumulator (0..n, per plan year)
 │                                          └── Benefit (0..n, per Service)
 │
 └──initiates──▶ EligibilityInquiry ──produces──▶ EligibilityDetermination
                        │                                │
                        ├──▶ InquiryTrace                └──references──▶ SourceRecordRef (1..n)
                        └──▶ AuditRecord
```

---

## Member

The individual whose coverage is being verified. Identifying attributes only — no clinical data.

| Field | Type | Notes |
|---|---|---|
| `memberId` | `MemberId` (value type) | Payer-assigned identifier. Wraps a `String`; validates non-blank and configured format |
| `name` | `PersonName` | `family`, `given` (list), optional `prefix`/`suffix` |
| `birthDate` | `LocalDate` | Required for disambiguation |
| `gender` | `AdministrativeGender` | Enum; used only to distinguish same-name candidates |
| `subscriberId` | `Optional<MemberId>` | Present for dependents (edge case: newborn with no own identifier) |

**Source**: FHIR `Patient`. **Validation**: `memberId` non-blank; `birthDate` not in the future.

---

## Payer

The organization responsible for a coverage, and the unit of a rep's authorization scope.

| Field | Type | Notes |
|---|---|---|
| `payerId` | `PayerId` | Organization identifier |
| `name` | `String` | Display name |

**Source**: FHIR `Organization`.

---

## Coverage

The relationship between a member and a plan.

| Field | Type | Notes |
|---|---|---|
| `coverageId` | `CoverageId` | |
| `member` | `MemberId` | Beneficiary |
| `payer` | `PayerId` | |
| `planId` | `String` | |
| `planName` | `String` | |
| `groupNumber` | `Optional<String>` | |
| `status` | `CoverageStatus` | `ACTIVE`, `CANCELLED`, `DRAFT`, `ENTERED_IN_ERROR` |
| `period` | `CoveragePeriod` | `start` (required), `end` (`Optional<LocalDate>` — open-ended coverage) |
| `subscriberRelationship` | `SubscriberRelationship` | `SELF`, `SPOUSE`, `CHILD`, `OTHER` |
| `precedence` | `int` | From `Coverage.order`; lower = primary (FR-026) |
| `network` | `NetworkAffiliation` | `IN_NETWORK`, `OUT_OF_NETWORK`, `UNKNOWN` |

**Source**: FHIR `Coverage`. **Validation**: `period.end`, when present, is not before `period.start`;
`precedence` ≥ 1.

**`isActiveOn(LocalDate date)`** — the single predicate behind FR-001, and the most-tested method in the
codebase:

```text
status == ACTIVE
  AND !date.isBefore(period.start)
  AND (period.end.isEmpty() OR !date.isAfter(period.end.get()))
```

Note the inclusive bounds on both ends: coverage effective 2026-01-01 through 2026-12-31 is active on
both of those dates. Off-by-one here is the highest-consequence bug in the feature — it tells a covered
member they are not covered.

---

## Service

The procedure or service type a benefit question concerns.

| Field | Type | Notes |
|---|---|---|
| `code` | `ServiceCode` | Value type wrapping system + code (e.g. CPT, HCPCS) |
| `display` | `Optional<String>` | Human-readable description |

---

## Benefit

What a plan pays for one service under one coverage. Populated only when a service is specified.

| Field | Type | Notes |
|---|---|---|
| `coverageId` | `CoverageId` | Which coverage's benefits these are (FR-026) |
| `service` | `Service` | |
| `covered` | `CoveredStatus` | `COVERED`, `NOT_COVERED`, `UNDETERMINED` — `NOT_COVERED` is distinct from missing detail (FR-025) |
| `network` | `NetworkAffiliation` | Which network the amounts apply to (FR-022) |
| `copay` | `MonetaryAmount` | See below |
| `coinsuranceRate` | `Optional<Percentage>` | |
| `priorAuthorizationRequired` | `Trilean` | `YES`, `NO`, `UNKNOWN` — a boolean cannot express "not recorded" |
| `asOf` | `Instant` | As-of time of the benefit terms |

**Source**: FHIR `CoverageEligibilityResponse.insurance.item`.

---

## MonetaryAmount

The type that makes FR-024 enforceable.

| Field | Type | Notes |
|---|---|---|
| `amount` | `Optional<BigDecimal>` | Empty = **not recorded**. `Optional.of(ZERO)` = recorded as zero |
| `currency` | `Optional<Currency>` | Present iff `amount` is present |
| `provenance` | `Provenance` | `RECORDED` or `DERIVED` |

**Validation**: `amount` and `currency` are both present or both empty. A `DERIVED` instance must carry
its inputs (see `Accumulator`).

**Rendering rule**: an empty `amount` renders as "not available" — **never** as `0`, `$0.00`, `—`, or a
blank cell that a rep could read as zero. This is a UI contract as much as a domain one, and the
frontend has a dedicated component so the rule lives in one place.

---

## Accumulator

A point-in-time balance against a plan limit. This is where the FR-024 tension resolves concretely.

| Field | Type | Notes |
|---|---|---|
| `type` | `AccumulatorType` | `DEDUCTIBLE`, `OUT_OF_POCKET_MAX` |
| `scope` | `AccumulatorScope` | `INDIVIDUAL`, `FAMILY` |
| `planYear` | `PlanYear` | `start`/`end`; balances reset at the boundary (FR-027) |
| `allowed` | `MonetaryAmount` | The limit — FHIR `benefit.allowedMoney` |
| `used` | `MonetaryAmount` | Consumed to date — FHIR `benefit.usedMoney` |
| `remaining` | `MonetaryAmount` | **Derived**; see rule below |
| `asOf` | `Instant` | Balance as-of time, reported separately from coverage as-of (FR-023) |

**Derivation rule for `remaining`** — the only computation permitted anywhere in the feature:

```text
IF allowed.amount.isPresent()
   AND used.amount.isPresent()
   AND allowed.currency == used.currency
THEN remaining = MonetaryAmount(
        amount:     max(ZERO, allowed.amount - used.amount),
        currency:   allowed.currency,
        provenance: DERIVED)
ELSE remaining = MonetaryAmount.notRecorded()
```

Three constraints ride along, all testable:

1. `remaining` MUST be displayed together with both `allowed` and `used`, labelled as computed from
   them. A `DERIVED` amount rendered alone is an FR-024 violation.
2. `max(ZERO, …)` clamps the negative case (over-applied claims) rather than showing a negative
   remainder — but this clamp is itself a derivation, so the unclamped inputs remain visible.
3. When the requested date falls in a later plan year, `remaining` is **not** carried forward
   (FR-027): the accumulator for that year is fetched, or reported unavailable.

---

## EligibilityInquiry

One rep request in either mode.

| Field | Type | Notes |
|---|---|---|
| `inquiryId` | `InquiryId` | UUID; bound into the logging MDC and propagated through the agent loop |
| `mode` | `InquiryMode` | `QUERY`, `AGENT` |
| `requester` | `RepId` | Authenticated rep |
| `submittedAt` | `Instant` | |
| `criteria` | `Optional<SearchCriteria>` | Present in `QUERY` mode |
| `question` | `Optional<String>` | Present in `AGENT` mode |
| `evaluatedDate` | `Optional<LocalDate>` | Absolute date evaluated; for `AGENT` mode the resolution of a relative reference (FR-017) |
| `requestedService` | `Optional<Service>` | Present when benefit detail is requested |

**Validation**: exactly one of `criteria` / `question` is present, matching `mode`.

---

## SearchCriteria

Query Mode's structured input (FR-007).

| Field | Type |
|---|---|
| `memberId` | `Optional<MemberId>` |
| `name` | `Optional<PersonName>` |
| `birthDate` | `Optional<LocalDate>` |
| `payerId` | `Optional<PayerId>` |
| `serviceDate` | `LocalDate` (required) |

**Sufficiency rule (FR-008)** — a search executes only if:

```text
memberId is present
  OR (name.family is present AND birthDate is present)
```

Anything else is rejected with a message naming what is missing. A surname alone is the canonical
rejection case; the rule is deliberately strict because a loose match on a 5M-member population
produces a candidate list no rep can use.

---

## EligibilityDetermination

The outcome of an inquiry.

| Field | Type | Notes |
|---|---|---|
| `outcome` | `DeterminationOutcome` | The FR-004 set; see below |
| `evaluatedDate` | `LocalDate` | The absolute date evaluated |
| `coverageAsOf` | `Instant` | As-of time of coverage data (FR-005) |
| `matchedMembers` | `List<Member>` | Size 0, 1, or many — mirrors the outcome |
| `coverages` | `List<Coverage>` | Ordered by `precedence` |
| `benefits` | `List<Benefit>` | Empty unless a service was requested |
| `accumulators` | `List<Accumulator>` | |
| `references` | `Set<SourceRecordRef>` | **Non-empty** — enforced in the constructor |
| `narrative` | `Optional<String>` | Agent Mode's plain-language answer; never the source of truth |
| `unavailableReason` | `Optional<String>` | Populated for `INDETERMINATE`: what is missing (FR-013) |

**`DeterminationOutcome`** — the FR-004 set, which MUST NOT be collapsed:

| Value | Meaning |
|---|---|
`NO_MEMBER_MATCH` | No member matched. **Not** "not covered"
`MULTIPLE_MEMBER_MATCH` | Several matched; disclosure withheld pending selection (FR-009)
`NO_COVERAGE_ON_RECORD` | Member found, no coverage record exists
`COVERAGE_ACTIVE` | Coverage active on the evaluated date
`COVERAGE_INACTIVE` | Coverage found but not active on that date
`INDETERMINATE` | Could not be determined; `unavailableReason` explains why

The first two and the last are the ones most likely to be conflated in a UI, and doing so is the defect
FR-004 exists to prevent — a rep who hears "not covered" when the truth is "no match" gives a member
wrong information with full confidence.

**Invariants**:

- `references` non-empty **for outcomes that assert something about a member** — corrected during
  implementation. The uniform "always non-empty" rule stated earlier in this document cannot hold:
  `NO_MEMBER_MATCH` has nothing to cite, because the search returned no records, and requiring a
  citation there would force a fabricated one. `INDETERMINATE` is likewise exempt, since an abstention
  asserts nothing — but it must carry `unavailableReason`. The rule applies to
  `MULTIPLE_MEMBER_MATCH` (cite the candidates), `NO_COVERAGE_ON_RECORD` (cite the member record that
  proves they exist), `COVERAGE_ACTIVE`, and `COVERAGE_INACTIVE`. Enforced in the constructor and
  asserted by `DeterminationEngineTest$Citations`.
- `matchedMembers.size() == 0` iff outcome is `NO_MEMBER_MATCH`.
- `matchedMembers.size() > 1` iff outcome is `MULTIPLE_MEMBER_MATCH`, and then `coverages`,
  `benefits`, and `accumulators` are all empty.
- `outcome == INDETERMINATE` requires `unavailableReason` to be present.
- `benefits` non-empty requires `EligibilityInquiry.requestedService` to be present.

---

## SourceRecordRef

The citation primitive (FR-012).

| Field | Type | Notes |
|---|---|---|
| `resourceType` | `FhirResourceType` | `PATIENT`, `COVERAGE`, `COVERAGE_ELIGIBILITY_RESPONSE`, `ORGANIZATION`, `INSURANCE_PLAN` |
| `resourceId` | `String` | Logical ID on the source server |
| `versionId` | `Optional<String>` | Version read, when the server supplies one |
| `retrievedAt` | `Instant` | |

---

## InquiryTrace

The recorded execution of an inquiry (FR-033, Principle II).

| Field | Type | Notes |
|---|---|---|
| `inquiryId` | `InquiryId` | |
| `steps` | `List<TraceStep>` | Ordered |
| `tokenUsage` | `TokenUsage` | `inputTokens`, `outputTokens`, `cacheReadInputTokens`, `cacheCreationInputTokens` |
| `elapsed` | `Duration` | |
| `terminalStatus` | `TerminalStatus` | `COMPLETED`, `ABSTAINED`, `BUDGET_EXCEEDED`, `SOURCE_UNAVAILABLE`, `REFUSED`, `UNAUTHORIZED`, `FAILED` |

**`TraceStep`** is a sealed hierarchy: `ModelCall` (model id, effort, stop reason, per-call usage),
`ToolInvocation` (tool name, version, redacted input summary, outcome, duration), and
`BudgetCheck` (remaining tokens, remaining wall-clock, decision).

`REFUSED` is deliberately separate from `ABSTAINED` — the first is an API safety decline, the second is
the agent correctly declining to guess (research item 8). Merging them would make SC-005 unmeasurable.

`cacheReadInputTokens` is recorded because a silent cache invalidation produces no error, only cost
(risk R-6).

---

## AuditRecord

The durable, tamper-evident record of a member-data access (FR-030, FR-031).

| Field | Type | Notes |
|---|---|---|
| `auditId` | `AuditId` | |
| `inquiryId` | `InquiryId` | |
| `requester` | `RepId` | |
| `occurredAt` | `Instant` | |
| `mode` | `InquiryMode` | |
| `submittedCriteriaOrQuestion` | `String` | Verbatim, PHI-bearing — audit store only |
| `recordsAccessed` | `Set<SourceRecordRef>` | |
| `outcome` | `DeterminationOutcome` | |
| `amountsQuoted` | `List<QuotedAmount>` | Exact figures shown, with their as-of dates (FR-031) |
| `authorizationResult` | `AuthorizationResult` | `GRANTED`, `DENIED_OUT_OF_SCOPE` (FR-035) |
| `previousHash` / `entryHash` | `String` | Hash chain for tamper evidence |

**Storage**: Microsoft SQL Server, append-only. The application principal is granted `INSERT`/`SELECT`
and explicitly `DENY`-ed `UPDATE` and `DELETE` — enforced at the database, not in code. Retention six
years (HIPAA norm).

**This depends on the application not connecting as a sysadmin login.** `DENY` has no effect on members
of the `sysadmin` role, so an application running as `sa` can rewrite audit history despite the grants,
and the tamper-evidence chain then attests only to what the writer chose to record. Use a dedicated
low-privilege application login; keep `sa` for provisioning and migrations only.

JSON-valued trace columns are `NVARCHAR(MAX)` with a `CHECK (ISJSON(col) = 1)` constraint — SQL Server
has no `JSONB` equivalent, so validity is asserted rather than typed.

**`QuotedAmount`** captures `label`, `amount`, `currency`, `provenance`, and `asOf` — recording
`provenance` matters because a later dispute turns on whether a figure was recorded or derived.

---

## Rep and authorization

| Field | Type | Notes |
|---|---|---|
| `repId` | `RepId` | From the identity provider |
| `authorizedPayers` | `Set<PayerId>` | Scope (FR-029) |

**Enforcement**: applied inside the tool implementations and the query service, against the
authenticated principal — **never** by prompt instruction. The model cannot widen its own access by
reasoning about it, which is what makes FR-035 and scenario US2-8 (prompt injection) enforceable rather
than hopeful.

---

## State transitions

**Inquiry lifecycle** — the only states that exist:

```text
SUBMITTED ──▶ RESOLVING ──▶ COMPLETED
                  │
                  ├──▶ AWAITING_MEMBER_SELECTION ──▶ RESOLVING
                  ├──▶ AWAITING_CLARIFICATION ──▶ RESOLVING      (Agent Mode, FR-016)
                  ├──▶ FAILED                                     (FR-034)
                  └──▶ REJECTED                                   (FR-008 / FR-035)
```

Every terminal state writes an `AuditRecord` and an `InquiryTrace`. `FAILED` and `REJECTED` are
recorded with their point of failure — FR-034 exists because the absent record is the one a compliance
reviewer most needs.

**Coverage status** is read from the source of record and never transitioned by this feature — it is
read-only (FR-018).

---

## Explicitly out of the model

Recording what is absent, so a later reader doesn't assume an omission:

- **No clinical data.** No `Condition`, `Procedure`, `Observation`, or diagnosis. Eligibility does not
  need it, and HIPAA minimum-necessary says not to retrieve it.
- **No claims.** No `Claim` or `ExplanationOfBenefit`; accumulators come from
  `CoverageEligibilityResponse`, not from summing claims (research item 1).
- **No provider entities.** No `Practitioner` or `PractitionerRole` — network status is read from
  `Coverage` and `Benefit`, not computed from a provider directory.
- **No write-side types.** No `CoverageEligibilityRequest` builder for submission, no prior-auth
  request. The feature is read-only.
