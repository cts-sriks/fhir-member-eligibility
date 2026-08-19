# Feature Specification: FHIR Member Eligibility Search — Query Mode & Agent Mode

**Feature Branch**: `main` (no feature branch created — no `before_specify` hook is registered)

**Spec Directory**: `specs/001-fhir-eligibility-search`

**Created**: 2026-08-17

**Status**: Ready for planning — all clarifications resolved

**Input**: User description: "Users should be able to perform FHIR member eligibility search in query mode and agent mode"

## Clarifications Resolved

| # | Question | Answer |
|---|----------|--------|
| 1 | Which user population? | Payer-side service representatives answering member inquiries |
| 2 | Where does eligibility data come from? | A single internal repository of member, coverage, and benefit data |
| 3 | How deep does a determination go? | Coverage status **plus** service-level benefit detail |

## User Scenarios & Testing *(mandatory)*

<!--
  All four stories are in scope. Priority is build order, not a scope boundary: P1 is the
  narrowest viable slice, and each subsequent story layers onto a foundation already proven
  correct. P3 (audit) must land before any use against real member data.
-->

### User Story 1 - Query Mode: Structured Coverage Lookup (Priority: P1)

A service representative takes a call from a member asking whether they are still covered. The rep
fills in a small set of fields — member identifier, or name plus date of birth — along with the date
the member is asking about. The system finds the member, shows the coverage on record, and states
plainly whether that coverage is active for that date.

**Why this priority**: This is the irreducible core, and the fallback every other story depends on.
It is deterministic and auditable, and it stands alone: a rep who has only this can already answer
the single most common question they receive. If nothing else in this spec is ever built, this ships
as a complete product.

**Independent Test**: Fully testable by entering a known member identifier and date and confirming
the returned coverage status, period, plan, and payer match the source of record — with no
natural-language processing and no benefit data anywhere in the path.

**Acceptance Scenarios**:

1. **Given** a member with coverage active from 2026-01-01 to 2026-12-31, **When** the rep searches by
   that member's identifier for 2026-06-15, **Then** the system reports the coverage active and shows
   the coverage period, plan identification, and payer.
2. **Given** the same member, **When** the rep searches for 2025-06-15, **Then** the system reports no
   coverage active on that date and shows the actual coverage period so the rep can explain why.
3. **Given** criteria matching no member, **When** the rep submits the search, **Then** the system
   states that no member matched, and does not present an empty result as "not covered".
4. **Given** criteria matching more than one member, **When** the rep submits the search, **Then** the
   system lists candidates with enough distinguishing detail to choose between them and requires a
   selection before showing any coverage detail.
5. **Given** criteria insufficient to identify a member, such as a surname alone, **When** the rep
   submits the search, **Then** the system declines to search and names the additional criteria
   required.
6. **Given** a member found with no coverage record at all, **When** the result is shown, **Then** the
   system distinguishes "no coverage on record" from "coverage found but inactive".
7. **Given** a member holding two concurrent coverages, **When** the result is shown, **Then** both
   are listed with their precedence as recorded in the source.

---

### User Story 2 - Agent Mode: Conversational Eligibility Inquiry (Priority: P2)

The rep asks the question the way the member phrased it on the call — "is Maria Delgado still covered
if she comes in next Thursday?" — and gets a direct plain-language answer. The agent works out who
the member is, retrieves the coverage, and answers, showing which records it relied on. When it
cannot tell, it says so instead of guessing.

**Why this priority**: This is the differentiating capability and the reason the product is agentic
rather than a search form — it removes the translation step between what a member says and what a
form accepts. It sits below P1 because it draws on the same determination logic, and because an
unreliable conversational answer about coverage is worse than none: it should be built on a
foundation already proven correct in Query Mode.

**Independent Test**: Fully testable by posing natural-language questions with known correct answers
and verifying each answer matches the determination Query Mode produces for the equivalent
structured search, that every answer cites its supporting records, and that unanswerable questions
produce an abstention rather than an answer.

**Acceptance Scenarios**:

1. **Given** a member uniquely identifiable from the question, **When** the rep asks whether that
   member is covered on a stated date, **Then** the agent answers with the determination and
   identifies the specific member and coverage records it used.
2. **Given** a question whose answer is not derivable from available data, **When** the rep asks it,
   **Then** the agent states it cannot determine the answer and names what is missing — it does not
   estimate, infer, or generalize.
3. **Given** a question naming a member ambiguously, **When** the rep asks it, **Then** the agent asks
   a clarifying question rather than selecting among candidates on its own.
4. **Given** the same member and date, **When** the rep asks in Agent Mode and separately searches in
   Query Mode, **Then** both report the same determination.
5. **Given** a question unrelated to eligibility, **When** the rep asks it, **Then** the agent
   declines and states what it can help with.
6. **Given** a relative date such as "next Thursday", **When** the agent answers, **Then** it states
   the absolute date it evaluated so the rep can confirm the interpretation.
7. **Given** any Agent Mode inquiry, **When** it completes, **Then** no member, coverage, or benefit
   data has been created, modified, or deleted.
8. **Given** a question that attempts to redirect the agent toward a member the rep is not authorized
   to see, **When** the agent processes it, **Then** the request is refused and recorded.

---

### User Story 3 - Inquiry Audit Trail & Traceability (Priority: P3)

A compliance reviewer or support engineer needs to answer, after the fact, exactly what happened in a
given inquiry: who asked, what they asked, which member records were touched, what answer came back,
and — for Agent Mode — the full sequence of steps taken to get there. They retrieve this without
re-running the inquiry.

**Why this priority**: Not what a rep comes to the product for, but non-negotiable for operating on
protected health information and the only practical way to debug a non-deterministic agent. **This
story must be complete before the feature is used against real member data**, regardless of its
number here. It is a standalone deliverable: buildable, testable, and demonstrable against Query Mode
alone.

**Independent Test**: Fully testable by performing a set of inquiries, retrieving each one's audit
record, and confirming it contains requester identity, timestamp, criteria or question, records
accessed, and determination returned — and that a bad answer can be diagnosed from the record alone
with no re-execution.

**Acceptance Scenarios**:

1. **Given** any completed inquiry in either mode, **When** a reviewer retrieves its audit record,
   **Then** the record contains requester identity, time, criteria or question submitted, every member
   record accessed, and the determination returned.
2. **Given** an Agent Mode inquiry that produced a wrong answer, **When** an engineer reads its trace,
   **Then** they can reconstruct the exact sequence of retrievals and reasoning steps without
   re-running it.
3. **Given** an inquiry that accessed member data, **When** operational logs are inspected, **Then**
   protected health information is redacted there while remaining in the access-audit record.
4. **Given** an inquiry that failed or was abandoned partway, **When** its record is retrieved,
   **Then** the failure and the point of failure are recorded rather than the inquiry being absent.
5. **Given** an inquiry that quoted financial amounts, **When** its record is retrieved, **Then** the
   exact amounts shown and their as-of date are recorded as presented.

---

### User Story 4 - Service-Level Benefit Detail (Priority: P4)

The member's question is not just "am I covered" but "what will this cost me". The rep names the
service — an MRI, a specialist visit, a procedure code — and the system reports what the plan pays
and what the member owes: copay, coinsurance, how much deductible is left, whether the
out-of-pocket maximum has been reached, and whether prior authorization is required. Agent Mode
answers the same question conversationally.

**Why this priority**: The largest scope addition and the highest correctness risk in the feature —
quoting a dollar figure to a member creates an expectation the payer will be held to. Deliberately
last so that the narrow coverage answer is proven correct, audited, and trusted before financial
detail is layered on top. It is independently testable and independently deliverable against either
mode.

**Independent Test**: Fully testable by requesting benefit detail for known member/service pairs and
confirming every amount shown matches the source of record exactly, that unavailable amounts are
reported as unavailable rather than as zero, and that network status and accumulator as-of dates
accompany every quoted figure.

**Acceptance Scenarios**:

1. **Given** a member with active coverage and a specified service, **When** the rep requests benefit
   detail, **Then** the system reports applicable copay, coinsurance, deductible amount and remaining,
   out-of-pocket maximum and remaining, and whether prior authorization is required.
2. **Given** benefit detail is shown, **When** the rep reads it, **Then** the system states whether
   the amounts apply in-network or out-of-network.
3. **Given** accumulator balances that were last refreshed before today, **When** benefit detail is
   shown, **Then** the system states the as-of date of those balances distinctly from the coverage
   as-of time.
4. **Given** a service the plan does not cover, **When** the rep requests benefit detail, **Then** the
   system states the service is not covered — distinctly from "benefit detail unavailable".
5. **Given** a service for which an amount is absent from the source, **When** benefit detail is
   shown, **Then** that amount is reported as unavailable and never rendered as zero.
6. **Given** a member holding more than one coverage, **When** benefit detail is shown, **Then** the
   system identifies which coverage's benefits are being quoted.
7. **Given** a member asking "so what will I owe", **When** Agent Mode answers, **Then** it reports the
   recorded benefit values and does not present a computed total as an authoritative amount owed.
8. **Given** a service date in a plan year later than the current one, **When** benefit detail is
   requested, **Then** the system states that accumulator balances reset and does not carry current
   balances forward.

---

### Edge Cases

**Member identification**

- Criteria match no member — reported as "no match", never as "not covered".
- Criteria match several members, including same-name/different-birth-date cases.
- Member identifier is malformed or fails its expected check format.
- A dependent or newborn has no identifier of their own and must be found via a subscriber.
- An Agent Mode question names two or more different members at once.

**Coverage state**

- Member exists but has no coverage record on file.
- Coverage terminated before the date asked about, or not yet effective on it.
- Member holds several concurrent coverages — which is primary, which secondary.
- Coverage was changed retroactively after an earlier inquiry returned a different answer.
- Coverage period is open-ended with no termination date recorded.
- Date asked about is far in the future, beyond any recorded coverage period.

**Benefit detail**

- Deductible partially met; deductible fully met; out-of-pocket maximum reached.
- Accumulator balances are stale relative to today.
- Service is covered in-network only, and the context is out-of-network.
- Service requires prior authorization.
- Service code is valid but carries no benefit detail in the source.
- Service date falls in the next plan year, where accumulators reset.
- Plan has separate individual and family accumulators.
- Member has both a copay and coinsurance recorded for the same service.

**Data availability**

- The eligibility repository is unreachable or exceeds its timeout.
- A returned record is incomplete or fails validation.

**Agent Mode inputs**

- Question contains no usable member identifier.
- Question is ambiguous about the date, or specifies none.
- Question asks about a service or benefit the data does not describe.
- Question is off-topic, or attempts to induce the agent to ignore its instructions or reveal data
  about a member the rep is not authorized to see.
- Question asks the agent to calculate a total the source does not contain.
- Question is extremely long, or is empty.

**Authorization**

- A rep attempts an inquiry about a member outside their authorized membership.
- A rep's authorization is revoked mid-session.

## Requirements *(mandatory)*

### Functional Requirements

**Determination scope (mode-independent)**

- **FR-001**: System MUST allow a rep to determine whether a specified member has coverage active as
  of a specified date.
- **FR-002**: System MUST provide two interaction modes — Query Mode and Agent Mode — drawing their
  determinations from the same authoritative data.
- **FR-003**: For equivalent inputs, both modes MUST produce the same determination; a divergence
  between modes MUST be treated as a defect.
- **FR-004**: System MUST distinguish these outcomes explicitly and never conflate them: no member
  matched; several members matched; member matched with no coverage on record; coverage active for the
  date; coverage found but inactive for the date; determination could not be made.
- **FR-005**: System MUST state the as-of time of the eligibility information it presents.
- **FR-006**: System MUST state that a determination is informational and does not by itself guarantee
  payment.

**Query Mode**

- **FR-007**: Query Mode MUST accept structured criteria comprising member identifier, member name,
  date of birth, plan or payer, and date of service.
- **FR-008**: Query Mode MUST refuse to execute a search whose criteria cannot identify a member, and
  MUST name the additional criteria required.
- **FR-009**: Query Mode MUST require selection of a single member before disclosing coverage detail
  when more than one member matches.
- **FR-010**: Query Mode MUST display, for the selected member, coverage status, coverage period, plan
  identification, and responsible payer.
- **FR-011**: Query Mode MUST accept an optional service input — procedure or service type — that
  requests benefit detail for that service.

**Agent Mode**

- **FR-012**: Agent Mode MUST accept a natural-language question and return a direct answer in plain
  language.
- **FR-013**: Agent Mode MUST cite the specific member record, coverage record, and benefit record
  supporting every claim it states.
- **FR-014**: Agent Mode MUST abstain — stating that it cannot determine the answer and what is
  missing — rather than inferring, estimating, or generalizing from incomplete data.
- **FR-015**: Agent Mode MUST NOT use knowledge outside the retrieved records to reach a
  determination or to supply a benefit value.
- **FR-016**: Agent Mode MUST ask a clarifying question rather than choose among candidate members
  when the member cannot be uniquely identified.
- **FR-017**: Agent Mode MUST resolve relative dates to absolute dates and state the absolute date it
  evaluated.
- **FR-018**: Agent Mode MUST be read-only with respect to member, coverage, and benefit data.
- **FR-019**: Agent Mode MUST decline questions outside eligibility and benefit inquiry, and state
  what it can help with.
- **FR-020**: Agent Mode MUST declare a token and elapsed-time budget per inquiry and MUST surface a
  budget overrun as an explicit error rather than continuing indefinitely.

**Service-level benefit detail**

- **FR-021**: When a service is specified, the determination MUST include applicable copay,
  coinsurance percentage, deductible amount and remaining, out-of-pocket maximum and remaining, and
  whether prior authorization is required.
- **FR-022**: System MUST state whether quoted amounts apply in-network or out-of-network, and MUST
  NOT present one as the other.
- **FR-023**: System MUST state the as-of date of accumulator balances separately from the coverage
  as-of time.
- **FR-024**: System MUST NOT compute, estimate, or derive a financial amount absent from the source
  of record; an unavailable amount MUST be reported as unavailable and never rendered as zero.
- **FR-025**: System MUST state when the plan does not cover the specified service, distinctly from
  benefit detail being unavailable.
- **FR-026**: System MUST identify which coverage's benefits are quoted when the member holds more
  than one.
- **FR-027**: System MUST state that accumulator balances reset when the date asked about falls in a
  later plan year, and MUST NOT carry current balances forward.
- **FR-028**: Agent Mode MUST NOT present a derived or arithmetic result, such as an estimated total
  owed, as an authoritative benefit value.

**Access control, privacy, and audit**

- **FR-029**: System MUST restrict inquiries to authenticated reps and MUST limit each rep to members
  of the payer organizations they are authorized to serve.
- **FR-030**: System MUST record every inquiry with requester identity, timestamp, criteria or
  question submitted, member records accessed, and determination returned.
- **FR-031**: System MUST record the exact financial amounts presented and their as-of date whenever
  benefit detail is quoted.
- **FR-032**: System MUST redact protected health information from operational logs while retaining it
  in the access-audit record.
- **FR-033**: System MUST make an inquiry's full trace retrievable for review without re-executing the
  inquiry.
- **FR-034**: System MUST record inquiries that failed or were abandoned, including the point of
  failure.
- **FR-035**: System MUST reject and record an attempt to inquire about a member outside the rep's
  authorized membership.

**Failure behavior**

- **FR-036**: When the eligibility repository is unavailable or exceeds its timeout, System MUST report
  the failure explicitly and MUST NOT present cached, stale, or partial data as an authoritative
  determination.
- **FR-037**: System MUST bound its retries against an unavailable repository and MUST record each
  retry.

### Key Entities

- **Member**: The individual whose coverage is being verified. Identifying attributes only —
  identifier, name, date of birth, and enough demographic detail to disambiguate. Carries no clinical
  information for this feature.
- **Coverage**: The relationship between a member and a plan. Holds status, effective and termination
  dates, plan and group identification, the subscriber and the member's relationship to them, network
  affiliation, and precedence when several coverages coexist.
- **Payer**: The organization responsible for a coverage, and the unit of a rep's authorization scope.
- **Service**: The procedure or service type a benefit question is about.
- **Benefit**: What a plan pays for a given service — copay, coinsurance, prior-authorization
  requirement, and whether the terms are in-network or out-of-network.
- **Accumulator**: A point-in-time balance against a plan limit — deductible met and remaining,
  out-of-pocket maximum met and remaining — scoped to individual or family and to a plan year, and
  always carrying its own as-of date.
- **Eligibility Inquiry**: One rep request in either mode. Holds the mode used, the criteria or
  question submitted, the requester, and the time.
- **Eligibility Determination**: The outcome. Holds the outcome from the FR-004 set, any benefit
  detail returned, the date evaluated, the as-of times of the data, and references to the supporting
  records.
- **Inquiry Trace**: The recorded execution of an inquiry — for Agent Mode, the ordered sequence of
  retrievals and reasoning steps, sufficient to reconstruct how a determination was reached.
- **Audit Record**: The durable, tamper-evident record of a member-data access: who, what, when, which
  records, what was returned, and any amounts quoted.

## Success Criteria *(mandatory)*

### Measurable Outcomes

**Responsiveness**

- **SC-001**: 95% of Query Mode coverage searches return a determination within 3 seconds of
  submission.
- **SC-002**: 90% of Agent Mode inquiries return an answer within 15 seconds of submission.
- **SC-003**: 95% of benefit-detail requests return within 5 seconds of submission.

**Correctness and grounding**

- **SC-004**: 100% of determinations shown to a rep are traceable to the specific records that
  produced them.
- **SC-005**: Against a labeled evaluation set, Agent Mode reaches the correct determination for at
  least 95% of answerable coverage questions.
- **SC-006**: Against the same set, Agent Mode abstains rather than answering incorrectly on at least
  98% of unanswerable questions.
- **SC-007**: Agent Mode produces zero determinations unsupported by a cited record across the
  evaluation set.
- **SC-008**: Query Mode and Agent Mode agree on the determination for 100% of paired equivalent
  inputs in the evaluation set.
- **SC-009**: 100% of financial amounts presented match the source of record exactly.
- **SC-010**: Zero estimated, computed, or derived financial amounts are presented as authoritative
  across the evaluation set.
- **SC-011**: 100% of quoted amounts are accompanied by their network status and their accumulator
  as-of date.

**Compliance**

- **SC-012**: 100% of member-data accesses appear in the audit trail with requester identity and
  timestamp.
- **SC-013**: A reviewer can retrieve the full trace of any inquiry within the audit-retention period
  in under 60 seconds.
- **SC-014**: Zero unauthorized member-data disclosures across acceptance and evaluation testing.

**Adoption and business outcome**

- **SC-015**: A new rep completes their first correct coverage lookup without training or assistance
  in under 3 minutes.
- **SC-016**: Reps resolve a multiple-match result to the correct single member in under 60 seconds in
  90% of cases.
- **SC-017**: Average handling time for a coverage or benefit inquiry falls by at least 50% against
  the current pre-feature process.
- **SC-018**: Escalations caused by a rep quoting incorrect benefit information do not increase
  against the pre-feature baseline.

## Assumptions

**Scope boundaries**

- The feature is read-only. It creates, modifies, and deletes nothing in member, coverage, benefit, or
  accumulator data.
- Determining eligibility and reporting recorded benefit terms are in scope. Adjudicating claims,
  submitting claims, submitting or deciding prior authorizations, and handling appeals are out of
  scope.
- One member per inquiry. Batch or bulk verification across many members is out of scope for v1.
- Reps serve their own organization's membership. Cross-payer federation to external endpoints is out
  of scope for v1; the determination path is nonetheless kept source-agnostic so federation remains
  possible later without reworking it.
- Verifying the identity of the caller on the phone is handled by existing call-center process and is
  out of scope for this feature. The feature authorizes the *rep*, not the caller.
- English-language inquiries only for v1.
- A browser-based interface is assumed; no native mobile application in v1.
- Both modes share a single determination path, so the two cannot drift apart in substance — an
  architectural assumption made to satisfy FR-003.

**Domain and compliance**

- A determination is informational and does not constitute a guarantee of payment. This is the
  standard eligibility-inquiry disclaimer and is assumed to apply, which is why FR-024 and FR-028
  forbid derived figures: a quoted number a member relies on is a commitment in practice even when
  disclaimed.
- The data handled is protected health information. HIPAA minimum-necessary applies to what is
  retrieved and what is shown.
- Audit records are retained for six years, following the HIPAA norm, unless the organization
  specifies otherwise.
- Coverage precedence and coordination of benefits are read from the source of record rather than
  computed by this feature.
- Accumulator balances in the repository lag real time by some refresh interval. The feature discloses
  the lag (FR-023) rather than attempting to correct for it.

**Environment and dependencies**

- A single internal repository holds member, coverage, benefit, and accumulator data and exposes it in
  FHIR form; it is the authoritative source of record for this feature.
- Rep authentication is provided by the organization's existing identity provider; this feature
  consumes it rather than implementing it.
- Authorization data mapping reps to the payer organizations they may serve is available from an
  existing source.
- A durable store exists for audit records with tamper-evident retention.
- Agent Mode depends on a model provider. Per-inquiry token and latency budgets are declared (FR-020),
  and model or prompt changes are gated on the evaluation set behind SC-005 through SC-011.
