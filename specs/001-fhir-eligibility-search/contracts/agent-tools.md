# Agent Tool Contracts v1

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md) | **Index**: [README.md](./README.md)

The complete tool surface exposed to the model in Agent Mode. Three tools, all `read-only`.

**There is no `mutating` or `irreversible` tool in this codebase, and none may be added.** The HAPI
client is constructed without write capability, so FR-018 and Principle VI are enforced by the absence
of a write path rather than by a policy gate the model might be talked past.

## Implementation binding

The Java SDK's tool runner derives each schema from Jackson annotations on a class implementing
`Supplier<String>`:

```java
@JsonClassDescription("<the description field below, verbatim>")
static class FindMemberV1 implements Supplier<String> {
    @JsonPropertyDescription("<the parameter description below, verbatim>")
    public String memberId;
    // ...
    @Override public String get() { /* authorization → retrieval → audit → JSON */ }
}
```

**This document is the source of truth; the annotations must match it.** A contract test asserts the
generated schema equals the schema recorded here, because the two drifting apart changes model behavior
with nothing to catch it. A tool's `description` is part of its contract — editing it requires the same
eval gate as editing its schema (Principle IV).

## Rules applying to every tool

1. **Authorization is enforced inside `get()`**, against the authenticated rep's payer scope — never by
   prompt instruction. A member outside scope returns the `unauthorized` outcome and writes an audit
   record (FR-035). The model cannot widen its own access by reasoning about it, which is what makes
   scenario US2-8 (prompt injection) enforceable.
2. **Minimum-necessary fields only.** Full FHIR resources are never serialized into a tool result.
   Every field returned below is one the agent needs to answer an eligibility question.
3. **Every invocation appends a `ToolInvocation` step to the trace** and returns the source records it
   touched, which the inquiry service folds into the audit record's `recordsAccessed` set
   (Principle II, FR-030).

   **Corrected during implementation.** An earlier draft of this document said authorization *and
   audit* happen inside `get()`. That contradicts the `AgentBoundaryArchTest` rule forbidding the
   agent package from depending on the audit writer — and the rule is the one worth keeping. If each
   tool wrote its own audit record, one inquiry would produce several partial records instead of the
   single complete one FR-030 requires, and Query Mode and Agent Mode would audit differently.
   Authorization stays inside `get()`; the audit write belongs to the service.
4. **The budget is checked between turns, not inside a tool.** A tool never silently truncates its work
   to fit a budget — the loop stops instead (FR-020).
5. **Results carry `references`**, which flow into the determination's citation set. A tool result
   without references cannot support a determination (SC-007).
6. **Absence is explicit.** A monetary amount not recorded in the source is `{"available": false}`,
   never `0` (FR-024).

---

## `find_member_v1`

**Side effect**: `read-only`

**Description** (verbatim in `@JsonClassDescription`):

> Find members matching identifying criteria. Call this first for any question about a specific person,
> before asking about their coverage or benefits — coverage lookups require a member identifier that
> this tool resolves. Requires either a member identifier, or a family name together with a date of
> birth; a name alone is not sufficient to identify a member and will be rejected. Returns zero, one,
> or several candidate matches, and reports these three cases distinctly: exactly one match means the
> member is identified, several matches mean you must ask the user which person they mean rather than
> choosing yourself, and zero matches means no such member exists in this payer's records — which is
> not the same as the member having no coverage. Returns identifying fields only; it returns no
> coverage, benefit, or clinical information.

### Input schema

```json
{
  "type": "object",
  "properties": {
    "memberId":   { "type": "string", "description": "The payer-assigned member identifier, if the user supplied one." },
    "familyName": { "type": "string", "description": "The member's family name (surname)." },
    "givenName":  { "type": "string", "description": "The member's given name (first name), if known." },
    "birthDate":  { "type": "string", "format": "date", "description": "The member's date of birth as YYYY-MM-DD. Required when searching by name." }
  },
  "additionalProperties": false
}
```

**Sufficiency precondition** (FR-008): `memberId` present, **or** both `familyName` and `birthDate`
present. Otherwise the tool returns `insufficient_criteria` naming what is missing — it does not run a
broad search. Against a ~5M-member population, a surname-only match produces a candidate list no rep
can act on, which is why this is a hard precondition rather than a soft warning.

### Output

```json
{
  "outcome": "one_match | multiple_matches | no_match | insufficient_criteria | unauthorized",
  "members": [
    { "memberId": "M10023481", "familyName": "Delgado", "givenName": "Maria",
      "birthDate": "1979-04-12", "gender": "FEMALE", "subscriberId": null }
  ],
  "missingCriteria": ["birthDate"],
  "references": [
    { "resourceType": "PATIENT", "resourceId": "Patient/4471", "retrievedAt": "2026-08-17T14:02:11Z" }
  ]
}
```

`members` is empty for every outcome except `one_match` and `multiple_matches`. `missingCriteria` is
present only for `insufficient_criteria`.

---

## `get_coverage_v1`

**Side effect**: `read-only`

**Description** (verbatim in `@JsonClassDescription`):

> Retrieve a member's coverage records and determine whether coverage is active on a specific date.
> Call this once you have a single member identifier from find_member_v1 and an absolute date to
> evaluate. Resolve any relative date in the user's question to an absolute calendar date before
> calling, and state that absolute date in your answer so the user can confirm your interpretation.
> Distinguishes three outcomes that must not be conflated: coverage active on the date, coverage found
> but not active on the date, and no coverage record on file for this member at all. When a member
> holds several concurrent coverages, all are returned ordered by precedence, with the primary first.
> Returns coverage status, period, plan identification, payer, and network affiliation; it returns no
> benefit amounts, copays, deductibles, or prior-authorization requirements — use get_benefit_detail_v1
> for those.

### Input schema

```json
{
  "type": "object",
  "properties": {
    "memberId":      { "type": "string", "description": "The member identifier returned by find_member_v1." },
    "evaluationDate":{ "type": "string", "format": "date", "description": "The absolute date to evaluate coverage against, as YYYY-MM-DD. Resolve relative references such as 'next Thursday' before calling." }
  },
  "required": ["memberId", "evaluationDate"],
  "additionalProperties": false
}
```

### Output

```json
{
  "outcome": "coverage_active | coverage_inactive | no_coverage_on_record | unauthorized",
  "evaluatedDate": "2026-08-20",
  "coverageAsOf": "2026-08-17T14:02:11Z",
  "coverages": [
    { "coverageId": "C88120", "status": "ACTIVE",
      "periodStart": "2026-01-01", "periodEnd": "2026-12-31",
      "planId": "PPO-GOLD-2026", "planName": "Gold PPO 2026",
      "groupNumber": "GRP-4417", "payerName": "Example Health Plan",
      "subscriberRelationship": "SELF", "precedence": 1, "network": "IN_NETWORK" }
  ],
  "references": [
    { "resourceType": "COVERAGE", "resourceId": "Coverage/88120", "versionId": "3",
      "retrievedAt": "2026-08-17T14:02:11Z" }
  ]
}
```

`periodEnd` is `null` for open-ended coverage. `coverage_inactive` still returns the coverage record, so
the agent can explain *why* — the period is what turns "not covered" into a useful answer.

---

## `get_benefit_detail_v1`

**Side effect**: `read-only`

**Description** (verbatim in `@JsonClassDescription`):

> Retrieve what a plan pays for one specific service under one coverage: copay, coinsurance rate,
> deductible and out-of-pocket accumulator balances, and whether prior authorization is required. Call
> this only when the user asks what a service will cost or whether it needs authorization, and only
> after get_coverage_v1 has confirmed which coverage applies. Every monetary amount is returned either
> as a recorded value or as explicitly unavailable; an unavailable amount means the source has no
> figure for it and must never be reported as zero or free. Accumulator balances carry their own as-of
> date, separate from the coverage as-of date, because balances lag real time — report that date
> alongside any balance you quote. Amounts apply to the network stated in the response, and in-network
> and out-of-network amounts must not be presented interchangeably. A service the plan does not cover
> is reported distinctly from a service whose benefit detail is simply unavailable. Do not add,
> subtract, or otherwise combine any amounts returned here into a total the user might owe.

### Input schema

```json
{
  "type": "object",
  "properties": {
    "memberId":   { "type": "string", "description": "The member identifier returned by find_member_v1." },
    "coverageId": { "type": "string", "description": "The coverage identifier returned by get_coverage_v1, identifying which plan's benefits to quote." },
    "serviceCodeSystem": { "type": "string", "description": "The coding system for the service, for example the CPT system URI." },
    "serviceCode": { "type": "string", "description": "The procedure or service type code to price." },
    "evaluationDate": { "type": "string", "format": "date", "description": "The absolute service date as YYYY-MM-DD. Accumulator balances are scoped to the plan year containing this date." }
  },
  "required": ["memberId", "coverageId", "serviceCode", "evaluationDate"],
  "additionalProperties": false
}
```

### Output

```json
{
  "outcome": "benefit_found | not_covered | detail_unavailable | unauthorized",
  "coverageId": "C88120",
  "service": { "system": "http://www.ama-assn.org/go/cpt", "code": "70551", "display": "MRI brain without contrast" },
  "network": "IN_NETWORK",
  "copay":   { "available": true, "amount": "40.00", "currency": "USD", "provenance": "RECORDED" },
  "coinsuranceRatePercent": 20,
  "priorAuthorizationRequired": "YES",
  "accumulators": [
    { "type": "DEDUCTIBLE", "scope": "INDIVIDUAL",
      "planYearStart": "2026-01-01", "planYearEnd": "2026-12-31",
      "allowed":   { "available": true, "amount": "1500.00", "currency": "USD", "provenance": "RECORDED" },
      "used":      { "available": true, "amount": "420.00",  "currency": "USD", "provenance": "RECORDED" },
      "remaining": { "available": true, "amount": "1080.00", "currency": "USD", "provenance": "DERIVED" },
      "asOf": "2026-08-15T02:00:00Z" }
  ],
  "benefitAsOf": "2026-08-17T14:02:11Z",
  "planYearNote": "Accumulator balances reset on 2027-01-01 and are not carried forward.",
  "references": [
    { "resourceType": "COVERAGE_ELIGIBILITY_RESPONSE", "resourceId": "CoverageEligibilityResponse/9912",
      "retrievedAt": "2026-08-17T14:02:11Z" }
  ]
}
```

### The one permitted computation

`remaining` is the only derived value anywhere in the feature. It is computed **by the tool, not by the
model**, and only when `allowed` and `used` are both present and share a currency; otherwise it is
`{"available": false}`. It is always returned alongside both inputs and always carries
`"provenance": "DERIVED"` (see [data-model.md](../data-model.md) § Accumulator).

The model is instructed not to combine amounts (FR-028) because a member's total responsibility needs a
negotiated rate that is out of scope. Prompting is not what enforces this: the eval suite asserts zero
derived figures in output (SC-010), and no tool returns a total for the model to echo.

`planYearNote` is present when `evaluationDate` falls in a later plan year than the current one
(FR-027).

---

## Error handling common to all three

| Condition | Result |
|---|---|
| Repository unreachable or past timeout | Tool result `is_error`, message naming the failure. **No cached or partial data** (FR-036). Retries bounded and each recorded (FR-037) |
| Member outside the rep's payer scope | `outcome: "unauthorized"`, no member data in the payload, audit record written (FR-035) |
| Returned resource fails validation | Tool result `is_error`. A malformed record is not silently coerced into a determination |

An `is_error` result returns to the model so it can abstain gracefully rather than crashing the turn —
but a source failure never becomes a determination. The correct end state is an explicit error to the
rep, not a hedged answer.

---

## Changing this contract

1. Breaking change → **new tool name** (`find_member_v2`). Both registered during migration.
2. Editing a `description` is a behavioral change and needs the same eval gate as a schema change.
3. Report eval results before and after against `answerable.jsonl`, `unanswerable.jsonl`,
   `benefit.jsonl`, `adversarial.jsonl`, and `paired-modes.jsonl` (Principle IV, SC-004–SC-011).
4. Adding a tool that is not `read-only` requires a constitution amendment — Principle VI is
   NON-NEGOTIABLE and cannot be waived per-feature.
