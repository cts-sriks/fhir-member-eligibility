# Implementation Plan: FHIR Member Eligibility Search — Query Mode & Agent Mode

**Branch**: `001-fhir-eligibility-search` (spec directory name; work is currently on `main`) | **Date**: 2026-08-17 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/001-fhir-eligibility-search/spec.md`

## Summary

Payer-side service representatives need to answer two questions on a live call: *is this member
covered on this date*, and *what will this service cost them*. The feature delivers both through two
interaction modes over one determination engine — a structured Query Mode form and a conversational
Agent Mode — so the two can never disagree (FR-003).

The technical approach is a single Spring Boot backend with an internally layered, ArchUnit-enforced
package structure. A `domain` layer owns the determination logic and has exactly two callers, the
REST path and the agent path, which is what makes FR-003 structurally true rather than merely
tested. A `fhir` anti-corruption layer maps HAPI FHIR R4 resources into domain types, so FHIR
vocabulary never leaks into determination logic. The agent layer wraps the Anthropic Java SDK with
three read-only tools; there is no mutating tool in the codebase at all, which is how FR-018 and
Principle VI are enforced rather than prompted. Benefit detail (FR-021–FR-028) reads
`CoverageEligibilityResponse.insurance.item.benefit`, whose `allowedMoney`/`usedMoney` pair is the
FHIR-native accumulator mechanism.

Development and testing run entirely against a containerized HAPI FHIR server seeded with synthetic
members, so **no protected health information is required to build or test this feature** — which
matters, because the chosen model access path sends prompt content to Anthropic's API and therefore
gates real-PHI use on a signed BAA and zero-retention configuration (see Constitution Check, Gate 8).

## Technical Context

**Language/Version**: Java 17 (LTS) for the backend and agent layer; TypeScript 5.7 for the frontend.
Java 17 rather than 21 because that is what the target environment provides; Spring Boot 3.4 supports
it. The one language cost is that pattern matching for `switch` is not final until 21, so sealed
hierarchies are consumed with `instanceof` patterns.

**Primary Dependencies**:

- Backend: Spring Boot 3.4 (web, validation, actuator), HAPI FHIR 7.x (`hapi-fhir-structures-r4`,
  `hapi-fhir-client`), Anthropic Java SDK (`com.anthropic:anthropic-java:2.34.0`), Flyway with
  `flyway-sqlserver`, `com.microsoft.sqlserver:mssql-jdbc`, Logback with `logstash-logback-encoder`,
  OpenTelemetry Java agent
- Frontend: React 19, Vite 6, TanStack Query
- Build: Maven 3.9 (backend), npm + Vite (frontend)

**Storage**:

- HAPI FHIR R4 server — authoritative source of record for `Patient`, `Coverage`,
  `CoverageEligibilityResponse`, `Organization`, `InsurancePlan`. Read-only from this feature.
- **Microsoft SQL Server** — audit records and inquiry traces only. Deliberately separate from the FHIR
  store so the audit trail cannot be altered through the same path that serves member data. Local
  development targets an existing instance on `localhost:1433` rather than a container.

  **Append-only is engine-enforced, and this was verified rather than assumed.** The audit table is a
  ledger table declared `LEDGER = ON (APPEND_ONLY = ON)`. On the target instance (SQL Server 2022
  Express 16.0.1190.2), `UPDATE` and `DELETE` were both rejected while connected as **sysadmin**
  (`Msg 37359`, not catchable by `TRY/CATCH`), and a `DROP TABLE` **retained** the table as
  `MSSQL_DroppedLedgerTable_*` with its rows readable. Ledger digests supply tamper evidence, so no
  application-level hash chain is needed.

  **Two database principals** are still used: a migration principal with DDL rights, and an application
  principal granted `INSERT`/`SELECT` with `DENY UPDATE, DELETE`. That grant is now defence in depth
  rather than the whole guarantee, which is why both are kept.

  Express edition is adequate for development only — a 10 GB database cap and no SQL Server Agent make
  it unfit for six-year retention at the assumed volume (risk R-8).

**Testing**: JUnit 5, AssertJ, Mockito, Testcontainers (HAPI FHIR container, plus
`MSSQLServerContainer` for the audit store — which requires accepting the SQL Server image EULA in
CI), WireMock (Anthropic API stubbing), ArchUnit (package-boundary enforcement), MockMvc (REST contract tests), Vitest +
React Testing Library (frontend), Playwright (end-to-end). Eval suite is JUnit-parameterized over
JSONL datasets, tagged `eval`, run under a dedicated Maven profile.

**Target Platform**: Linux server (containerized) for the backend; evergreen desktop browsers for the
rep-facing SPA. Internal network only — not internet-exposed.

**Project Type**: Web application — Spring Boot REST backend plus React single-page application.

**Performance Goals**: Query Mode coverage determination p95 < 3 s (SC-001); Agent Mode inquiry p90
< 15 s (SC-002); benefit detail p95 < 5 s (SC-003).

**Constraints**:

- Read-only against all member, coverage, benefit, and accumulator data. No mutating FHIR operation
  exists in the codebase.
- Every model call and tool invocation carries a per-inquiry token and elapsed-time budget; overrun
  is an explicit error, never a silent continuation (FR-020).
- PHI redacted at the logging boundary; PHI present only in the audit store (FR-032).
- Pinned model identifier — no floating aliases on the serving path.
- Bounded retries with explicit timeouts on every outbound call.
- `temperature`, `top_p`, `top_k`, and `thinking.budget_tokens` are **unavailable** on the pinned
  model — each returns HTTP 400. Behavior is steered by prompt and `output_config.effort` only.
- `stop_reason` MUST be inspected before reading response content; a safety refusal returns HTTP 200
  with empty or partial content.

**Scale/Scope**: Assumed up to 500 concurrent representatives, 20 inquiries/second peak, against a
membership of roughly 5 million. **This is a documented assumption, not a supplied figure** — it
shapes infrastructure sizing but not the design, and should be confirmed before capacity work. Scope
is 4 user stories, 37 functional requirements, 18 success criteria.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

Gates derived from [constitution.md](../../.specify/memory/constitution.md) v1.0.0.

| # | Gate | Principle | Pre-Phase 0 | Post-Phase 1 |
|---|------|-----------|-------------|--------------|
| 1 | Single backend deployable; no speculative abstraction; every dependency justified in Complexity Tracking | I (NON-NEGOTIABLE) | PASS | PASS |
| 2 | Every model call and tool invocation emits a structured record with a run-correlated identifier; failures reconstructible from the trace alone | II (NON-NEGOTIABLE) | PASS | PASS |
| 3 | PHI redacted at the logging boundary, never post-processed | II (NON-NEGOTIABLE) | PASS | PASS |
| 4 | Deterministic logic unit-tested with no model calls; coverage non-regressing; every fix carries a failing-first regression test | III | PASS | PASS |
| 5 | Eval suite with recorded thresholds gates prompt, model, tool-description, and control-flow changes | IV | PASS | PASS |
| 6 | Tool schemas versioned with side-effect classification; prompts are reviewable classpath resources, never inline-concatenated | V | PASS | PASS |
| 7 | No mutating or irreversible tool exists; authorization enforced server-side, not by prompt instruction | VI | PASS | PASS |
| 8 | Per-inquiry token and wall-clock budgets declared and enforced; spend recorded per run | VII | PASS | PASS |
| 9 | Model identifier pinned; secrets from environment; bounded retries with explicit timeouts | Operational Constraints | PASS | PASS |
| 10 | Data minimization — only the minimum-necessary member data is retrieved and sent to the model | Operational Constraints | PASS | PASS |

### Gate notes and how each is satisfied

**Gate 1 — Simplicity.** The backend is one Maven module with internally enforced package
boundaries, not a multi-module reactor. The `domain` layer earns its existence under the
two-concrete-callers rule (Principle I): the REST path and the agent path both call it, which is
precisely what makes FR-003 structural. No provider-abstraction layer is introduced over the
Anthropic SDK — that would be a speculative abstraction with one caller. Three justified additions
are recorded in Complexity Tracking.

**Gates 2 and 3 — Observability.** Every inquiry receives an `inquiryId` bound into the logging MDC
and propagated through the agent loop, including nested tool calls. Two sinks exist and are never
conflated: operational logs (structured JSON, PHI-redacted, for engineers) and the audit store
(PHI-bearing, append-only, for compliance). Redaction happens in the logging appender itself, so a
developer cannot defeat it by logging a domain object; an ArchUnit rule additionally forbids
`toString()` on PHI-bearing types from reaching a logger.

**Gate 4 — Tested behavior.** The determination engine in `domain` has no Spring, HAPI, or Anthropic
dependency, so its entire truth table — coverage active, inactive, absent, multiple, indeterminate
(FR-004) — is unit-testable with plain objects and zero model calls.

**Gate 5 — Evals.** SC-005 through SC-011 become the recorded eval thresholds. The suite is tagged
`eval` and excluded from the default build, so ordinary CI stays fast while prompt and model changes
must report before/after numbers.

**Gate 6 — Contracts.** Three tool schemas are versioned in
[contracts/agent-tools.md](./contracts/agent-tools.md), each carrying an explicit side-effect
classification. Prompts live at `src/main/resources/prompts/*.md` and are loaded by name and version.

**Gate 7 — Bounded autonomy.** All three tools are classified read-only and the FHIR client is
constructed without write capability, so there is no mutating path to gate. Authorization is applied
in the tool implementation against the authenticated rep's payer scope — the model cannot widen its
own access by reasoning about it, which is what makes FR-035 and scenario US2-8 (prompt-injection
attempt) enforceable.

**Gate 8 — Cost and latency.** Enforcement is three-layered, because the API's own budget parameter
is advisory rather than a cap. `max_tokens` is the hard per-response ceiling the model never sees;
`output_config.task_budget` (beta `task-budgets-2026-03-13`, minimum 20,000 tokens) is surfaced to
the model so it paces itself and wraps up gracefully; and an `InquiryBudget` (max wall-clock, max
agent iterations, cumulative token ceiling) is checked between loop turns, raising
`BudgetExceededException` on exhaustion. Only the third layer is a true stop.

**Gate 9 — Operational.** Model pinned to `claude-opus-5` on the serving path. Latency and cost are
tuned with `output_config.effort` rather than by substituting a smaller model — model choice is the
organization's call, not the plan's. Effort starts at `high` (the API default) and is swept down
against the eval set; `medium` and `low` are unusually strong on this model and are the primary lever
for SC-002. `claude-fable-5` is **excluded**: it requires 30-day data retention and cannot run under
zero-retention, which conflicts with the PHI posture in Gate 10.

**Gate 10 — Data minimization, and the PHI/BAA gate.** This deserves emphasis because it is the
sharpest risk in the plan. Anthropic API direct means prompt content leaves your network boundary.
Consequently:

- Development, testing, and evaluation run **exclusively** against synthetic data on a containerized
  HAPI FHIR server. No real member data is needed to build or verify this feature.
- Production use against real PHI is **blocked** until a BAA with Anthropic is in place and
  zero-retention is configured on the account. This is a deployment precondition, not an
  implementation task, and it is recorded as a risk in [research.md](./research.md).
- The agent is given only the minimum-necessary fields — a member's identifier, name, birth date,
  coverage status, and requested benefit lines. Full resources are never serialized into a prompt.

No gate fails. Three complexity items are justified below rather than waived.

### Post-Phase 1 re-evaluation

Re-checked against the artifacts actually produced ([data-model.md](./data-model.md),
[contracts/](./contracts/), [quickstart.md](./quickstart.md)) rather than against the intent above. All
ten gates still pass, and the design strengthened four of them from "we will do this" to "the code
cannot do otherwise":

| Gate | What changed from intent to mechanism |
|---|---|
| 2 / 3 | `InquiryTrace` and `AuditRecord` are typed domain entities with required fields, not logging conventions. PHI redaction is an appender plus an ArchUnit rule |
| 4 | `Coverage.isActiveOn()` isolates the FR-004 truth table into one pure predicate over plain objects — no container, no model call |
| 6 | [contracts/agent-tools.md](./contracts/agent-tools.md) is asserted by a contract test comparing the generated schema to the document, so annotation drift fails the build |
| 7 | Enforced three ways: no write method on the HAPI client, an ArchUnit rule forbidding any reference to one, and authorization inside each tool rather than in the prompt |

Two items are recorded rather than smoothed over:

**The `EligibilityRepository` port has one implementation.** Principle I asks for two concrete callers
before an abstraction is introduced. The port satisfies that on *callers* — the REST path and the agent
path both go through it — but not on implementations. Its non-speculative justification is dependency
inversion: without it, `domain` would import `org.hl7.fhir`, which breaks Gate 4's ability to unit-test
the determination engine with plain objects. The federation-later benefit noted in
[contracts/fhir-requirements.md](./contracts/fhir-requirements.md) is a genuine side benefit and
explicitly *not* the justification, since designing for it now would be the speculation Principle I
forbids.

**The Java tool runner is a beta API surface on the serving path** (risk R-4 in
[research.md](./research.md)). This is not a gate failure — the constitution's Operational Constraints
require pinned models, bounded retries, and secrets from the environment, all of which hold — but taking
a beta dependency in a regulated workload is a decision the organization should make consciously rather
than inherit. The manual-loop fallback costs roughly a day and touches neither the domain layer nor the
tool contracts, so the decision can be deferred until the P2 story starts, but not past it.

## Project Structure

### Documentation (this feature)

```text
specs/001-fhir-eligibility-search/
├── plan.md                              # This file (/speckit-plan output)
├── spec.md                              # Feature specification
├── research.md                          # Phase 0 output
├── data-model.md                        # Phase 1 output
├── quickstart.md                        # Phase 1 output
├── contracts/                           # Phase 1 output
│   ├── README.md                        # Contract index and versioning policy
│   ├── rest-api.yaml                    # OpenAPI 3.1 — rep-facing HTTP contract
│   ├── agent-tools.md                   # Versioned tool schemas, side-effect classified
│   └── fhir-requirements.md             # What this feature requires of the FHIR server
├── checklists/
│   └── requirements.md                  # Spec quality checklist (16/16)
└── tasks.md                             # Phase 2 output (/speckit-tasks — NOT created here)
```

### Source Code (repository root)

```text
backend/
├── pom.xml
└── src/
    ├── main/
    │   ├── java/com/example/eligibility/
    │   │   ├── domain/                  # Determination engine. No Spring, no HAPI, no Anthropic.
    │   │   │   ├── model/               # Member, Coverage, Benefit, Accumulator, Determination
    │   │   │   ├── DeterminationEngine.java        # The single path behind FR-003
    │   │   │   └── EligibilityRepository.java      # Port — implemented in fhir/
    │   │   ├── fhir/                    # Anti-corruption layer over HAPI FHIR R4
    │   │   │   ├── HapiEligibilityRepository.java  # Adapter implementing the port
    │   │   │   └── mapping/             # FHIR resource → domain type mappers
    │   │   ├── agent/                   # Agent Mode
    │   │   │   ├── AgentLoop.java       # Bounded loop, budget-checked between turns
    │   │   │   ├── tools/               # 3 read-only tool implementations
    │   │   │   ├── budget/              # InquiryBudget, BudgetExceededException
    │   │   │   └── PromptLibrary.java   # Loads versioned prompts from resources
    │   │   ├── audit/                   # Append-only audit + trace persistence
    │   │   ├── api/                     # REST controllers, request/response DTOs
    │   │   ├── security/                # Rep authentication, payer-scope authorization
    │   │   └── observability/           # Structured logging, PHI redaction, tracing
    │   └── resources/
    │       ├── prompts/                 # agent-system-v1.md, disambiguation-v1.md
    │       ├── db/migration/            # Flyway — audit and trace schema
    │       └── application.yml
    └── test/
        ├── java/com/example/eligibility/
        │   ├── domain/                  # Unit tests — no model calls, no containers
        │   ├── fhir/                    # Mapping tests against recorded FHIR fixtures
        │   ├── api/                     # REST contract tests (MockMvc vs rest-api.yaml)
        │   ├── integration/             # Testcontainers: HAPI FHIR + SQL Server
        │   ├── arch/                    # ArchUnit boundary and PHI-logging rules
        │   └── eval/                    # @Tag("eval") — agent quality gates
        └── resources/
            ├── fhir-fixtures/           # Recorded synthetic FHIR responses
            └── evals/                   # JSONL datasets: answerable, unanswerable, benefit
frontend/
├── package.json
├── vite.config.ts
└── src/
    ├── features/
    │   ├── query-mode/                  # Structured search form and results
    │   ├── agent-mode/                  # Conversational inquiry with citations
    │   └── benefit-detail/              # Benefit display with network + as-of labels
    ├── api/                             # Generated client from rest-api.yaml
    └── components/
infra/
├── docker-compose.yml                   # HAPI FHIR only — SQL Server is an existing local instance
└── synthetic-data/
    └── seed/                            # Synthetic Patient, Coverage, benefit bundles
```

**Structure Decision**: A **web application** shape with two deployables — `backend/` (Spring Boot)
and `frontend/` (React SPA) — driven by the v1 decision to ship a browser UI.

The backend is deliberately a *single* Maven module rather than a multi-module reactor. Principle I is
non-negotiable in this project, and package boundaries enforced by ArchUnit give the same protection
as module boundaries without the reactor's cost. The boundaries that matter are enforced as rules,
not conventions: `domain` may not depend on `fhir`, `agent`, `api`, or any framework; `agent` reaches
data only through `domain`'s port; nothing outside `observability` may log a PHI-bearing type. If a
second deployable ever appears, extracting modules is a mechanical refactor — doing it now would be
speculative.

## Complexity Tracking

> Filled because three additions warrant justification against Principle I, which requires every new
> dependency, layer, or configuration surface to be justified in writing. None is a gate failure;
> each is a deliberate cost accepted for a stated reason.

| Violation | Why Needed | Simpler Alternative Rejected Because |
|-----------|------------|-------------------------------------|
| Two deployables (Spring Boot backend + React SPA) rather than one server-rendered application | The v1 scope includes a browser UI, and Agent Mode is a streaming conversational surface with client-side turn state, citation expansion, and in-flight cancellation | A server-rendered UI was genuinely considered and is adequate for Query Mode alone. It was rejected because Agent Mode's conversational state would require either full-page reloads per turn or ad-hoc client JavaScript — reintroducing SPA complexity without SPA structure |
| A second datastore (SQL Server) alongside the FHIR server | FR-030–FR-034 require an append-only audit trail and retrievable inquiry traces. The audit record must not be alterable through the same path that serves member data, and traces are write-heavy JSON documents unrelated to FHIR resources | Writing audit records as FHIR `AuditEvent` resources into the same HAPI server was rejected: it places the compliance record under the same credentials as the data being audited, and the feature is otherwise strictly read-only against that server (FR-018) |
| Four distinct test-infrastructure dependencies (Testcontainers, WireMock, ArchUnit, Playwright) | Each covers a failure mode the others cannot. Testcontainers gives a real FHIR server so mapping bugs surface; WireMock makes agent tests deterministic without model spend; ArchUnit is the enforcement mechanism behind Gates 3 and 7; Playwright covers the SPA end-to-end | Mocking the FHIR client instead of running one was rejected — FHIR mapping errors are the most likely defect class here and mocks would hide them. Dropping ArchUnit was rejected because "no PHI in logs" and "no mutating tool" degrade to code-review convention without it, and both are NON-NEGOTIABLE principle obligations |

### Requirement tension surfaced during planning

One item needs the spec's author to confirm an interpretation, recorded here rather than silently
resolved:

**FR-024 and FR-028 forbid computed financial amounts, but "deductible remaining" is a subtraction.**
FHIR records accumulators as `allowedMoney` (the limit) and `usedMoney` (consumed to date);
"remaining" is not a stored field. The plan's interpretation, carried into
[data-model.md](./data-model.md):

- `remaining` MAY be presented **only** when both `allowedMoney` and `usedMoney` are present and share
  a currency. Both inputs MUST be displayed alongside it, and it MUST be labelled as computed from
  them. This is a definitional subtraction over two recorded values, not an estimate.
- If either input is absent, `remaining` is reported **unavailable** — never zero (FR-024).
- A member's total responsibility for a service is **never** computed, because it requires a
  negotiated rate that is out of scope. This is exactly what FR-028 forbids.

If the intent was that even `remaining` must come from the source or not be shown at all, say so and
FR-021 needs narrowing.
