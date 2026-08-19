---

description: "Task list for FHIR Member Eligibility Search — Query Mode & Agent Mode"
---

# Tasks: FHIR Member Eligibility Search — Query Mode & Agent Mode

**Input**: Design documents from `/specs/001-fhir-eligibility-search/`

**Prerequisites**: [plan.md](./plan.md), [spec.md](./spec.md), [research.md](./research.md), [data-model.md](./data-model.md), [contracts/](./contracts/), [quickstart.md](./quickstart.md)

**Tests**: **Included.** Not the template default — this feature's own governing documents require them:
constitution Principle III (every change ships with tests, coverage non-regressing), Principle IV (eval
suite with recorded thresholds gates prompt/model changes), and plan.md Gates 4–5.

**On test ordering**: Principle III explicitly leaves test-first as the author's choice, so the tasks
below do **not** mandate writing tests before implementation. Two exceptions where order does matter:

- **ArchUnit rules (T029–T032)** are the enforcement mechanism for two NON-NEGOTIABLE gates. Write them
  early so violations fail immediately rather than accumulating.
- **Any regression test for a bug** must fail before the fix (Principle III).

**Organization**: Grouped by user story so each is independently implementable, testable, and shippable.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependency on incomplete work)
- **[Story]**: US1–US4, mapping to spec.md user stories
- Exact file paths in every task

## Path Conventions

Web application per plan.md § Structure Decision — single Maven backend module with ArchUnit-enforced
package boundaries, plus a separate SPA:

- Backend: `backend/src/main/java/com/example/eligibility/`, `backend/src/test/java/com/example/eligibility/`
- Frontend: `frontend/src/`
- Infrastructure: `infra/`

> `com.example.eligibility` is a placeholder pending resolution of `TODO(PROJECT_NAME)` in the
> constitution. Settle the group id in T002 and use it consistently thereafter.

## Local demonstrability: two deliberate deviations from the plan

Docker is unavailable on the development machine, and the plan named a containerised HAPI FHIR server as
the source of record. Left alone that made **every** eligibility request return 502 — the determination
engine, the six FR-004 outcomes, coordination of benefits, benefit detail, the audit trail, and the whole
UI were describable but not demonstrable. Two additions remove that blockage without weakening anything:

1. **`SqlServerEligibilityRepository`** (profile `db`) reads members, coverages, benefits and
   accumulators from a real SQL Server database, `eligibility_source`. Mutually exclusive with
   `HapiEligibilityRepository`, so exactly one implementation of the port exists at any time.

   The schema and its synthetic rows are generated from the same canonical bundles in
   `infra/synthetic-data/seed` by `infra/sql-server/generate-source-data.py`, so the SQL dataset cannot
   drift from the FHIR one. Two properties of the schema are load-bearing rather than incidental: every
   money column is nullable and paired with a currency column under a CHECK constraint, making a
   half-present amount unrepresentable (FR-024); and `period_end` is nullable to mean *open-ended*, with
   no far-future sentinel that later queries would read as a real end date.

   The application principal holds `SELECT` and is `DENY`ed INSERT, UPDATE, DELETE and EXECUTE on the
   schema, so FR-018 stays a guarantee enforced by the engine rather than a policy the code observes.
   `SourceReadOnlyTest` additionally asserts that every statement in the repository is a `SELECT` and
   that nothing in the package calls a mutating `JdbcTemplate` method.

   > An interim `FixtureEligibilityRepository` served the same bundles from the classpath and has been
   > **removed** along with `backend/src/main/resources/fixtures/`. There is no static member data left in
   > the application.
2. **`NoAuthSecurityConfig` + `NoAuthRepPrincipalResolver`** (profile `noauth`) remove the bearer-token
   requirement for local use. **Authentication only** — payer-scope *authorization* still runs in full,
   so the FR-029 / FR-035 behaviour on show is the real behaviour. Startup fails unless `dev` is also
   active, so the bypass fails closed on any path towards a real deployment.

What this genuinely does **not** cover, and what stays unverified until a FHIR server is reachable:
HTTP failure handling and timeouts, bounded retries, server-side search semantics, the capability
statement, and whether the search parameters we send are the ones a real server understands.
`HapiEligibilityRepository` owns all of those.

One further consequence of the SQL path worth stating plainly: because the database stores *domain*
values (`IN_NETWORK`, precedence `1`) rather than FHIR ones, the `db` profile does **not** exercise
`PatientMapper`, `CoverageMapper` or `BenefitMapper`. Their normalisation runs once at seed time instead.
Those mappers keep their own unit tests and are used by the HAPI adapter, but a defect in one would not
surface through a local demo.

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Repository scaffolding, local stack, and synthetic data — nothing story-specific

- [X] T001 Create directory structure per plan.md § Source Code (`backend/`, `frontend/`, `infra/`)
- [X] T002 Create `backend/pom.xml` with Java 17, Spring Boot 3.4, HAPI FHIR R4 (`hapi-fhir-structures-r4`, `hapi-fhir-client`), `com.anthropic:anthropic-java:2.34.0`, Flyway plus `flyway-sqlserver`, `com.microsoft.sqlserver:mssql-jdbc`, `logstash-logback-encoder`; settle the final group id here
- [X] T003 [P] Create `frontend/package.json`, `frontend/vite.config.ts`, `frontend/tsconfig.json` with React 19, TypeScript 5.7, Vite 6, TanStack Query
- [X] T004 [P] Create `infra/docker-compose.yml` running HAPI FHIR R4 on `:8090` only (the audit store is an existing local SQL Server on `localhost:1433`, not a container), plus `infra/sql-server/provision-local.sql` creating the `eligibility_audit` database and a dedicated low-privilege application login — run as `sa`, but **the application must not use `sa`** (risk R-7)
- [X] T005 [P] Create `backend/src/main/resources/application.yml` with FHIR base URL, timeouts, model id, budget defaults, and the audit datasource as `${AUDIT_DB_URL}` / `${AUDIT_DB_USER}` / `${AUDIT_DB_PASSWORD}` placeholders — **no credential literals in any committed file** (constitution Operational Constraints)
- [X] T006 [P] Create `.gitignore`, `.dockerignore`, `frontend/.prettierignore` covering `target/`, `node_modules/`, `dist/`, `*.log`, `.env*`
- [X] T007 [P] Configure Spotless and Checkstyle in `backend/pom.xml`
- [X] T008 [P] Configure ESLint and Prettier in `frontend/eslint.config.js` and `frontend/.prettierrc`
- [X] T009 Create synthetic FHIR seed bundles in `infra/synthetic-data/seed/` covering every fixture class in contracts/fhir-requirements.md § Development and test environment
- [X] T010 Create `infra/synthetic-data/seed.sh` (idempotent load) and `infra/synthetic-data/verify-seed.sh` (asserts every fixture class present, so edge-case tests cannot pass vacuously)
- [X] T011 [P] Add Maven `eval` profile in `backend/pom.xml` that includes JUnit tag `eval`, excluded by default
- [X] T012 [P] Create `.github/workflows/ci.yml` running build, unit, arch, integration, and frontend tests — **without** the `eval` profile, so CI spends no tokens

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Shared domain vocabulary, observability, security, and the audit write path

**⚠️ CRITICAL**: No user story work can begin until this phase completes

**Note on the audit split** — worth understanding before starting, because getting it wrong is
discovered late: FR-030 requires *every* inquiry recorded, so the minimal append-only **write** path is
foundational (T020–T022) and US1 cannot ship without it. US3 (P3) delivers the reviewer-facing
**retrieval**, trace assembly, and tamper-evidence chain. Both halves are needed before real member
data is used.

### Domain vocabulary

- [X] T013 [P] Create identifier value types (`MemberId`, `PayerId`, `CoverageId`, `InquiryId`, `RepId`, `AuditId`) in `backend/src/main/java/com/example/eligibility/domain/model/ids/`
- [X] T014 [P] Create `MonetaryAmount` and `Provenance` in `backend/src/main/java/com/example/eligibility/domain/model/MonetaryAmount.java` — the FR-024 type; `amount`/`currency` present together or both empty, and *not recorded* must be representable distinctly from *recorded zero*
- [X] T015 [P] Create enums (`DeterminationOutcome`, `CoverageStatus`, `NetworkAffiliation`, `InquiryMode`, `TerminalStatus`, `Trilean`, `AccumulatorType`, `AccumulatorScope`, `CoveredStatus`, `AdministrativeGender`, `SubscriberRelationship`) in `backend/src/main/java/com/example/eligibility/domain/model/`
- [X] T016 [P] Create `PersonName`, `CoveragePeriod`, `PlanYear`, `Percentage`, `Service`, `ServiceCode` value types in `backend/src/main/java/com/example/eligibility/domain/model/`
- [X] T017 [P] Create `SourceRecordRef` and `FhirResourceType` in `backend/src/main/java/com/example/eligibility/domain/model/SourceRecordRef.java`
- [X] T018 Define the `EligibilityRepository` port interface in `backend/src/main/java/com/example/eligibility/domain/EligibilityRepository.java` — domain-typed signatures only, no FHIR types
- [X] T019 [P] Unit-test `MonetaryAmount` in `backend/src/test/java/com/example/eligibility/domain/MonetaryAmountTest.java`, including that not-recorded never equals recorded zero

### Audit write path and trace

- [X] T020 Create Flyway migration `backend/src/main/resources/db/migration/V1__audit_and_trace.sql` (T-SQL): audit table as `LEDGER = ON (APPEND_ONLY = ON)` — confirmed supported on the target instance — trace tables with JSON columns as `NVARCHAR(MAX)` plus `CHECK (ISJSON(col) = 1)`, and `GRANT INSERT, SELECT` with `DENY UPDATE, DELETE` to the application principal as defence in depth
- [X] T021 Create `AuditRecord`, `QuotedAmount`, `AuthorizationResult` in `backend/src/main/java/com/example/eligibility/audit/` plus an insert-only JDBC writer over the SQL Server datasource
- [X] T022 Create `InquiryTrace`, the sealed `TraceStep` hierarchy (`ModelCall`, `ToolInvocation`, `BudgetCheck`), and `TokenUsage` in `backend/src/main/java/com/example/eligibility/audit/trace/`

### Observability

- [X] T023 Configure structured JSON logging in `backend/src/main/resources/logback-spring.xml` with `logstash-logback-encoder`, and bind `inquiryId` into the MDC
- [X] T024 Implement PHI redaction **in the Logback appender** in `backend/src/main/java/com/example/eligibility/observability/PhiRedactingConverter.java` — redaction at the boundary, not post-processing, so a developer cannot defeat it by logging a domain object (Gate 3)
- [X] T025 [P] Configure the OpenTelemetry Java agent and trace context propagation in `backend/src/main/resources/application.yml`

### Cross-cutting infrastructure

- [X] T026 [P] Implement RFC 9457 `Problem` and a global exception handler in `backend/src/main/java/com/example/eligibility/api/ProblemHandler.java` — problem bodies must never carry member data
- [X] T027 [P] Configure JWT resource-server security and `RepPrincipal` (rep identity plus `authorizedPayers`) in `backend/src/main/java/com/example/eligibility/security/`
- [X] T028 Implement `PayerScopeAuthorizationService` in `backend/src/main/java/com/example/eligibility/security/PayerScopeAuthorizationService.java` (FR-029, FR-035) — server-side only, never consulted via prompt
- [X] T029 [P] ArchUnit rule: `domain` may not depend on Spring, HAPI, Anthropic, or Jackson — in `backend/src/test/java/com/example/eligibility/arch/DomainPurityArchTest.java`
- [X] T030 [P] ArchUnit rule: no PHI-bearing type may reach a logger — in `backend/src/test/java/com/example/eligibility/arch/PhiLoggingArchTest.java` (Gate 3)
- [X] T031 [P] ArchUnit rule: no reference to any FHIR `create`/`update`/`delete` method anywhere — in `backend/src/test/java/com/example/eligibility/arch/ReadOnlyArchTest.java` (Gate 7, FR-018)
- [X] T032 [P] ArchUnit rule: `agent` reaches data only through the `domain` port, and nothing interpolates dynamic content into `PromptLibrary` output — in `backend/src/test/java/com/example/eligibility/arch/AgentBoundaryArchTest.java` (FR-003, cache integrity per risk R-6)
- [X] T033 Configure the HAPI `IGenericClient` bean **without write capability**, with explicit connect/read timeouts and bounded retries, in `backend/src/main/java/com/example/eligibility/fhir/FhirClientConfig.java` (FR-036, FR-037)
- [X] T034 Implement the FHIR capability-statement startup assertion in `backend/src/main/java/com/example/eligibility/fhir/CapabilityStatementVerifier.java` — fail fast at boot per contracts/fhir-requirements.md, not mid-inquiry

**Checkpoint**: Domain vocabulary, audit writes, observability, security, and architecture gates are in
place. User story work can begin.

---

## Phase 3: User Story 1 — Query Mode: Structured Coverage Lookup (Priority: P1) 🎯 MVP

**Goal**: A rep enters a member identifier (or name plus birth date) and a date, and gets a definitive
coverage determination with its period, plan, and payer.

**Independent Test**: Enter a known member identifier and date; confirm coverage status, period, plan,
and payer match the source of record — with no natural-language processing and no benefit data anywhere
in the path.

### Tests for User Story 1

- [X] T035 [P] [US1] Unit-test `Coverage.isActiveOn` truth table in `backend/src/test/java/com/example/eligibility/domain/CoverageActiveOnTest.java` — **inclusive on both bounds**; coverage effective 2026-01-01 through 2026-12-31 is active on both dates. Off-by-one here tells a covered member they have no coverage
- [X] T036 [P] [US1] Unit-test `SearchCriteria` sufficiency in `backend/src/test/java/com/example/eligibility/domain/SearchCriteriaSufficiencyTest.java` — surname alone rejected (FR-008)
- [X] T037 [P] [US1] Unit-test `DeterminationEngine` across all six FR-004 outcomes in `backend/src/test/java/com/example/eligibility/domain/DeterminationEngineTest.java` — plain objects, no container, no model call
- [X] T038 [P] [US1] Unit-test that `EligibilityDetermination` cannot be constructed with an empty reference set in `backend/src/test/java/com/example/eligibility/domain/DeterminationEngineTest.java` — consolidated into the `Citations` nested class rather than a separate file, since both exercise the same constructor (SC-007)
- [X] T039 [P] [US1] Mapping tests for `Patient` and `Coverage` against recorded fixtures in `backend/src/test/java/com/example/eligibility/fhir/PatientCoverageMappingTest.java` — fixtures are inline text blocks rather than files under `fhir-fixtures/`, so each absent-element case sits beside the assertion it drives; recorded whole-response fixtures still belong in the integration tests
- [ ] T040 [P] [US1] REST contract test for `POST /api/v1/eligibility/search` against contracts/rest-api.yaml in `backend/src/test/java/com/example/eligibility/api/SearchContractTest.java`
- [ ] T041 [US1] Integration test of the outcome matrix in `backend/src/test/java/com/example/eligibility/integration/OutcomeMatrixIT.java` (~~Testcontainers HAPI~~ — **no longer blocked**: runnable against the `fixtures` profile with no container, see § Local demonstrability) — asserts `NO_MEMBER_MATCH`, `MULTIPLE_MEMBER_MATCH`, `NO_COVERAGE_ON_RECORD`, and `COVERAGE_ACTIVE` are four distinct results. The highest-value test in the feature: `NO_MEMBER_MATCH` rendered as "not covered" is its most damaging failure mode
- [ ] T042 [US1] Integration test that underspecified criteria return 422 **and execute no FHIR search** in `backend/src/test/java/com/example/eligibility/integration/InsufficientCriteriaIT.java`
- [ ] T043 [US1] Integration test that a multiple-match result withholds coverage detail until selection in `backend/src/test/java/com/example/eligibility/integration/MemberDisambiguationIT.java` (FR-009)
- [ ] T044 [US1] Integration test that a source outage yields 502/504 with no cached or partial data, and an audit record with `SOURCE_UNAVAILABLE`, in `backend/src/test/java/com/example/eligibility/integration/SourceUnavailableIT.java` (FR-036) — **not blocked by Docker**: run *without* the `fixtures` profile and point `eligibility.fhir.base-url` at a closed port, which drives the real `FhirClientConnectionException` path. Verified manually already: 502 returned, and an audit row written on the failure path

> **T041–T044, T109–T110 status.** All six are unblocked and none needs Docker; they remain open only as
> unwritten work, not as deferred work. Every behaviour they assert has been verified manually against
> the running stack (all six outcomes distinct, 422 on underspecified criteria, disambiguation withholding
> coverage, 502 on outage with an audit row, out-of-network amounts pilled distinctly, per-accumulator
> `asOf` separate from `coverageAsOf`) — but a manual check is not a regression test, so they stay open.
> Note they need the local SQL Server audit database, since the audit write is part of what they assert.
- [ ] T045 [P] [US1] Playwright end-to-end test of the Query Mode flow in `frontend/tests/e2e/query-mode.spec.ts`

### Implementation for User Story 1

- [X] T046 [P] [US1] Create the `Member` entity in `backend/src/main/java/com/example/eligibility/domain/model/Member.java` — **pulled forward into Phase 2**: T018's port signatures reference it, so Foundational could not compile without it
- [X] T047 [P] [US1] Create the `Coverage` entity with `isActiveOn(LocalDate)` in `backend/src/main/java/com/example/eligibility/domain/model/Coverage.java` — **pulled forward into Phase 2** for the same reason as T046
- [X] T048 [P] [US1] Create `Payer` in `backend/src/main/java/com/example/eligibility/domain/model/Payer.java` and the sufficiency rule in `backend/src/main/java/com/example/eligibility/domain/MemberSearch.java` — named `MemberSearch` rather than `SearchCriteria`, since it lives beside the port it parameterises
- [X] T049 [US1] Create `EligibilityDetermination` in `backend/src/main/java/com/example/eligibility/domain/model/EligibilityDetermination.java` — constructor enforces non-empty `references` and every invariant in data-model.md
- [X] T050 [US1] Implement `DeterminationEngine` in `backend/src/main/java/com/example/eligibility/domain/DeterminationEngine.java` — **the single determination path both modes call**, which is what makes FR-003 structural rather than merely tested
- [X] T051 [P] [US1] Implement the `Patient` → `Member` mapper in `backend/src/main/java/com/example/eligibility/fhir/mapping/PatientMapper.java`
- [X] T052 [P] [US1] Implement the `Coverage` → domain mapper in `backend/src/main/java/com/example/eligibility/fhir/mapping/CoverageMapper.java` — absent `period.end` means open-ended, **not** expired
- [X] T053 [US1] Implement `HapiEligibilityRepository.findMembers` and `.findCoverages` (`findBenefitDetail` returns `UNAVAILABLE` until T119/T118 land) in `backend/src/main/java/com/example/eligibility/fhir/HapiEligibilityRepository.java`, distinguishing an empty bundle from a transport error
- [X] T054 [US1] Implement `EligibilityQueryService` in `backend/src/main/java/com/example/eligibility/api/EligibilityQueryService.java`, wiring authorization → retrieval → determination → audit write
- [X] T055 [US1] Implement `EligibilitySearchController` for `POST /api/v1/eligibility/search` in `backend/src/main/java/com/example/eligibility/api/EligibilitySearchController.java`
- [X] T056 [P] [US1] Create request/response DTOs matching contracts/rest-api.yaml in `backend/src/main/java/com/example/eligibility/api/dto/`
- [X] T057 [US1] Wire the audit write for Query Mode inquiries in `backend/src/main/java/com/example/eligibility/api/EligibilityQueryService.java` (FR-030, using T021)
- [ ] T058 [P] [US1] Generate the typed frontend API client from contracts/rest-api.yaml into `frontend/src/api/` — **partially done**: `frontend/src/api/types.ts` is hand-written and will drift from the contract. Still needs generation
- [X] T059 [P] [US1] Build the Query Mode search form in `frontend/src/features/query-mode/SearchForm.tsx` with client-side sufficiency hinting
- [X] T060 [US1] Build the determination result view in `frontend/src/features/query-mode/DeterminationResult.tsx` — renders all six outcomes as visually distinct states, plus the FR-006 disclaimer
- [ ] T061 [US1] Build the member disambiguation picker in `frontend/src/features/query-mode/MemberPicker.tsx` (FR-009)

**Checkpoint**: Query Mode is fully functional, audited, and independently shippable. This is the MVP.

---

## Phase 4: User Story 2 — Agent Mode: Conversational Eligibility Inquiry (Priority: P2)

**Goal**: A rep asks the question as the member phrased it and gets a plain-language answer with cited
records — or an explicit abstention when the data cannot support an answer.

**Independent Test**: Pose natural-language questions with known answers; verify each matches the Query
Mode determination for the equivalent structured search, that every answer cites its supporting records,
and that unanswerable questions abstain rather than answer.

### Tests for User Story 2

- [X] T062 [P] [US2] Contract test asserting the generated tool schemas equal contracts/agent-tools.md, in `backend/src/test/java/com/example/eligibility/agent/ToolSchemaContractTest.java` — annotation drift changes model behavior with nothing else to catch it
- [ ] T063 [P] [US2] WireMock-based agent loop test in `backend/src/test/java/com/example/eligibility/agent/AgentLoopTest.java` — deterministic, no token spend
- [ ] T064 [P] [US2] Test that `stop_reason == "refusal"` is handled before reading content, and recorded as `REFUSED` distinctly from `ABSTAINED`, in `backend/src/test/java/com/example/eligibility/agent/RefusalHandlingTest.java` (research item 8)
- [ ] T065 [US2] Integration test `InquiryBudgetIntegrationTest` in `backend/src/test/java/com/example/eligibility/integration/InquiryBudgetIntegrationTest.java` — overrun surfaces as an explicit error with `BUDGET_EXCEEDED`; partial work is never presented as an answer (FR-020)
- [ ] T066 [US2] Integration test of the clarification round-trip in `backend/src/test/java/com/example/eligibility/integration/ClarificationFlowIT.java` — the agent asks rather than choosing among candidates (FR-016)
- [ ] T067 [US2] Integration test that an out-of-scope member request is refused and audited even when the question attempts prompt injection, in `backend/src/test/java/com/example/eligibility/integration/PromptInjectionIT.java` (FR-035, US2 scenario 8)
- [ ] T068 [P] [US2] Create eval datasets `answerable.jsonl`, `unanswerable.jsonl`, `adversarial.jsonl`, `paired-modes.jsonl` in `backend/src/test/resources/evals/`
- [ ] T069 [US2] Eval `CorrectnessEvalTest` (SC-004 ≥95% on answerable) in `backend/src/test/java/com/example/eligibility/eval/CorrectnessEvalTest.java`, tagged `eval`
- [ ] T070 [US2] Eval `AbstentionEvalTest` (SC-005 ≥98% abstention, SC-006 zero uncited determinations) in `backend/src/test/java/com/example/eligibility/eval/AbstentionEvalTest.java`, tagged `eval`
- [ ] T071 [US2] Eval `ModeParityEvalTest` (SC-008, 100% agreement) in `backend/src/test/java/com/example/eligibility/eval/ModeParityEvalTest.java`, tagged `eval`
- [ ] T072 [US2] Integration test `PromptCacheIntegrationTest` asserting `cacheReadInputTokens > 0` on a second identical-prefix request, in `backend/src/test/java/com/example/eligibility/integration/PromptCacheIntegrationTest.java` (risk R-6 — a silent invalidation raises no error, only cost)
- [ ] T073 [P] [US2] Playwright end-to-end test of the Agent Mode chat in `frontend/tests/e2e/agent-mode.spec.ts`

### Implementation for User Story 2

- [X] T074 [US2] Configure the Anthropic client bean in `backend/src/main/java/com/example/eligibility/agent/AnthropicConfig.java` — `AnthropicOkHttpClient.fromEnv()`, model pinned to `claude-opus-5`, `output_config.effort` configurable starting at `high`. Set **no** sampling parameters and **no** `thinking.budget_tokens`; both return HTTP 400 on this model
- [X] T075 [US2] Implement `PromptLibrary` loading versioned classpath resources in `backend/src/main/java/com/example/eligibility/agent/PromptLibrary.java` — no dynamic interpolation (enforced by T032)
- [X] T076 [US2] Author `backend/src/main/resources/prompts/agent-system-v1.md` with the conciseness and scope-discipline instructions from research item 10, and **no self-verification instruction** — on this model such an instruction causes over-verification with no capability gain
- [X] T077 [P] [US2] Implement the `find_member_v1` tool in `backend/src/main/java/com/example/eligibility/agent/tools/FindMemberV1.java` per contracts/agent-tools.md, with authorization and audit inside `get()`
- [X] T078 [P] [US2] Implement the `get_coverage_v1` tool in `backend/src/main/java/com/example/eligibility/agent/tools/GetCoverageV1.java`
- [X] T079 [US2] Implement `InquiryBudget` and `BudgetExceededException` in `backend/src/main/java/com/example/eligibility/agent/budget/` — the three layers from plan.md Gate 8: `max_tokens` hard ceiling, advisory `output_config.task_budget` (beta `task-budgets-2026-03-13`, minimum 20,000 tokens), and the between-turn check that is the only true stop
- [X] T080 [US2] Implement `AgentLoop` in `backend/src/main/java/com/example/eligibility/agent/AgentLoop.java` using the SDK tool runner with the `structured-outputs-2025-11-13` beta header, checking the budget between iterations and appending a trace step per turn
- [X] T081 [US2] Apply the prompt cache breakpoint (`cache_control` ephemeral, 1h TTL) to the last system block in `backend/src/main/java/com/example/eligibility/agent/AgentLoop.java`, so tool schemas and system prompt cache together (research item 7)
- [ ] T082 [US2] Implement structured determination extraction via the SDK's class-based `outputConfig` overload in `backend/src/main/java/com/example/eligibility/agent/DeterminationExtractor.java` — the typed object is the source of truth; narrative text is presentation only (research item 9)
- [X] T083 [US2] Implement refusal handling in `backend/src/main/java/com/example/eligibility/agent/AgentLoop.java` — inspect `stop_reason` before reading content; record `REFUSED` and surface an explicit error
- [ ] T084 [US2] Implement the clarification state machine (`AWAITING_CLARIFICATION` → resume) in `backend/src/main/java/com/example/eligibility/agent/ClarificationCoordinator.java`
- [X] T085 [US2] Implement `AgentInquiryController` for `POST /api/v1/eligibility/inquiries`, `GET /{id}`, and `POST /{id}/clarification` in `backend/src/main/java/com/example/eligibility/api/AgentInquiryController.java`
- [ ] T086 [US2] Implement the SSE stream endpoint `GET /api/v1/eligibility/inquiries/{id}/stream` in `backend/src/main/java/com/example/eligibility/api/AgentInquiryController.java`, emitting `progress`, `clarification`, `determination`, and `error` events per contracts/rest-api.yaml
- [X] T087 [US2] Record per-turn `ModelCall` trace steps including `tokenUsage` and `cacheReadInputTokens` in `backend/src/main/java/com/example/eligibility/agent/AgentLoop.java` (Principle II, Principle VII)
- [X] T088 [P] [US2] Build the Agent Mode chat surface in `frontend/src/features/agent-mode/AgentChat.tsx` consuming the SSE stream
- [X] T089 [P] [US2] Build the citation display in `frontend/src/features/agent-mode/Citations.tsx` — every stated determination shows its supporting records
- [ ] T090 [US2] Build the clarification prompt UI in `frontend/src/features/agent-mode/ClarificationPrompt.tsx`

**Checkpoint**: Both modes work, agree with each other, abstain correctly, and stay within budget.

---

## Phase 5: User Story 3 — Inquiry Audit Trail & Traceability (Priority: P3)

**Goal**: A compliance reviewer or support engineer can reconstruct exactly what happened in any
inquiry — who asked, what, which records were touched, what came back — without re-running it.

**Independent Test**: Perform a set of inquiries, retrieve each audit record, and confirm it contains
requester identity, timestamp, criteria or question, records accessed, and determination — and that a
bad answer is diagnosable from the record alone.

> **This story must be complete before the feature is used against real member data**, regardless of its
> P3 position. The foundational phase provides the write path; this story makes it reviewable.

### Tests for User Story 3

- [ ] T091 [P] [US3] REST contract test for `GET /api/v1/audit/inquiries/{id}` in `backend/src/test/java/com/example/eligibility/api/AuditContractTest.java`, including that a rep token gets 403
- [ ] T092 [P] [US3] Integration-test ledger verification in `backend/src/test/java/com/example/eligibility/audit/LedgerVerificationIT.java` — verification succeeds on an intact ledger, and the engine itself rejects any attempted `UPDATE`/`DELETE` on the audit table
- [ ] T093 [US3] Integration test that PHI appears in the audit record but **not** in operational logs, in `backend/src/test/java/com/example/eligibility/integration/PhiRedactionIT.java` (FR-032) — note the audit record for the same inquiry *should* contain the member identifier
- [ ] T094 [US3] Integration test that failed and abandoned inquiries are recorded with their point of failure, in `backend/src/test/java/com/example/eligibility/integration/FailedInquiryAuditIT.java` (FR-034) — the absent record is the one a reviewer most needs
- [ ] T095 [US3] Integration test reconstructing a full Agent Mode trace without re-execution, in `backend/src/test/java/com/example/eligibility/integration/TraceReconstructionIT.java` (FR-033, SC-013)
- [ ] T096 [P] [US3] Integration test that the application principal cannot `UPDATE` or `DELETE` audit rows, in `backend/src/test/java/com/example/eligibility/integration/AuditImmutabilityIT.java` — **must connect as the low-privilege application login**; run as `sa` this test passes while proving nothing (risk R-7)

### Implementation for User Story 3

- [X] T097 [US3] Implement ledger-digest verification in `backend/src/main/java/com/example/eligibility/audit/LedgerVerificationService.java`, querying `sys.database_ledger_blocks` — this **replaces** the hand-rolled hash chain, which the ledger table makes redundant (research item 14). Note in-database verification does not protect against a rogue DBA; external immutable digest storage is a production concern
- [ ] T098 [US3] Implement `AuditQueryService` assembling the `AuditBundle` (audit record plus trace) in `backend/src/main/java/com/example/eligibility/audit/AuditQueryService.java`
- [ ] T099 [US3] Implement `AuditController` for `GET /api/v1/audit/inquiries/{id}` in `backend/src/main/java/com/example/eligibility/api/AuditController.java`
- [ ] T100 [US3] Add the auditor role and enforce it on audit endpoints in `backend/src/main/java/com/example/eligibility/security/` — reps cannot read traces
- [ ] T101 [US3] Implement trace-step persistence and retrieval for all three step kinds in `backend/src/main/java/com/example/eligibility/audit/trace/TraceRepository.java`
- [ ] T102 [US3] Record terminal status on every inquiry exit path, including `FAILED`, `REJECTED`, `BUDGET_EXCEEDED`, `SOURCE_UNAVAILABLE`, `REFUSED`, and `UNAUTHORIZED`, in `backend/src/main/java/com/example/eligibility/api/EligibilityQueryService.java` and `backend/src/main/java/com/example/eligibility/agent/AgentLoop.java` (FR-034)
- [ ] T103 [P] [US3] Add Flyway migration `V2__audit_retention.sql` (T-SQL) documenting and configuring six-year retention in `backend/src/main/resources/db/migration/`

**Checkpoint**: Every inquiry is auditable and every trace retrievable. The feature is now
compliance-ready pending the deployment gate in risk R-1.

---

## Phase 6: User Story 4 — Service-Level Benefit Detail (Priority: P4)

**Goal**: A rep names a service and gets what the plan pays and what the member owes — copay,
coinsurance, deductible remaining, out-of-pocket status, and prior-authorization requirement.

**Independent Test**: Request benefit detail for known member/service pairs; confirm every amount
matches the source exactly, unavailable amounts are reported as unavailable rather than zero, and
network status and accumulator as-of dates accompany every figure.

> Deliberately last: quoting a dollar figure is the highest-correctness-risk act in the feature, and it
> belongs on a coverage answer already proven and audited.

### Tests for User Story 4

- [X] T104 [P] [US4] Unit-test the `Accumulator.remaining` derivation in `backend/src/test/java/com/example/eligibility/domain/AccumulatorDerivationTest.java` — derived only when `allowed` and `used` are both present and same-currency; **unavailable, never zero**, otherwise; negative clamped without hiding the inputs
- [X] T105 [P] [US4] Unit-test that a `DERIVED` amount is always accompanied by both inputs, in `backend/src/test/java/com/example/eligibility/domain/DerivedAmountDisplayTest.java` (FR-024)
- [X] T106 [P] [US4] Mapping tests for `CoverageEligibilityResponse` in `backend/src/test/java/com/example/eligibility/fhir/BenefitMappingTest.java`, covering a benefit line with `allowedMoney` but no `usedMoney`, and `item.excluded = true`
- [X] T107 [P] [US4] Unit-test that `NOT_COVERED` is distinct from `detail_unavailable` in `backend/src/test/java/com/example/eligibility/domain/CoveredStatusTest.java` (FR-025)
- [X] T108 [P] [US4] Unit-test plan-year reset behaviour in `backend/src/test/java/com/example/eligibility/domain/PlanYearResetTest.java` — balances are not carried forward (FR-027)
- [ ] T109 [US4] Integration test that in-network and out-of-network amounts are never presented interchangeably, in `backend/src/test/java/com/example/eligibility/integration/NetworkAffiliationIT.java` (FR-022)
- [ ] T110 [US4] Integration test that accumulator `asOf` is reported separately from `coverageAsOf`, in `backend/src/test/java/com/example/eligibility/integration/AsOfDisclosureIT.java` (FR-023, SC-011)
- [ ] T111 [US4] Eval `NoDerivedAmountEvalTest` (SC-010, zero derived figures beyond `remaining`) in `backend/src/test/java/com/example/eligibility/eval/NoDerivedAmountEvalTest.java`, tagged `eval` — dataset includes "so what will I owe?" phrasings, which is exactly what invites an invented total
- [ ] T112 [P] [US4] Create the `benefit.jsonl` eval dataset in `backend/src/test/resources/evals/benefit.jsonl`
- [ ] T113 [US4] Eval `AmountFidelityEvalTest` (SC-009, 100% match to source) in `backend/src/test/java/com/example/eligibility/eval/AmountFidelityEvalTest.java`, tagged `eval`
- [X] T114 [P] [US4] Frontend test that an unavailable amount renders as "not available" and never as `0`, `$0.00`, `—`, or an empty cell, in `frontend/src/features/benefit-detail/MonetaryAmountView.test.tsx`
- [ ] T115 [P] [US4] Playwright end-to-end test of benefit detail in `frontend/tests/e2e/benefit-detail.spec.ts`

### Implementation for User Story 4

- [X] T116 [P] [US4] Create the `Benefit` entity in `backend/src/main/java/com/example/eligibility/domain/model/Benefit.java`
- [X] T117 [US4] Create the `Accumulator` entity with the single permitted derivation in `backend/src/main/java/com/example/eligibility/domain/model/Accumulator.java` per data-model.md § Accumulator
- [X] T118 [US4] Implement the `CoverageEligibilityResponse` mapper in `backend/src/main/java/com/example/eligibility/fhir/mapping/BenefitMapper.java`, mapping absent money elements to not-recorded rather than zero
- [X] T119 [US4] Implement `HapiEligibilityRepository.findBenefitDetail` in `backend/src/main/java/com/example/eligibility/fhir/HapiEligibilityRepository.java`
- [X] T120 [US4] Extend `DeterminationEngine` to attach benefits and accumulators when a service is requested, in `backend/src/main/java/com/example/eligibility/domain/DeterminationEngine.java`
- [X] T121 [US4] Extend `POST /api/v1/eligibility/search` to accept `serviceCode` and return benefit detail in `backend/src/main/java/com/example/eligibility/api/EligibilitySearchController.java` and `backend/src/main/java/com/example/eligibility/api/EligibilityQueryService.java` (FR-011)
- [X] T122 [US4] Implement the `get_benefit_detail_v1` tool in `backend/src/main/java/com/example/eligibility/agent/tools/GetBenefitDetailV1.java` per contracts/agent-tools.md
- [ ] T123 [US4] Add the FR-028 no-combining instruction to `backend/src/main/resources/prompts/agent-system-v1.md` and re-run the eval suite, reporting before/after per Principle IV
- [X] T124 [P] [US4] Build the `MonetaryAmountView` component in `frontend/src/features/benefit-detail/MonetaryAmountView.tsx` — the single place the unavailable-versus-zero rule lives
- [X] T125 [US4] Build the benefit detail panel in `frontend/src/features/benefit-detail/BenefitPanel.tsx` showing network status, accumulator as-of dates, and derived amounts alongside their inputs
- [X] T126 [US4] Record `amountsQuoted` with provenance and as-of dates in the audit record (FR-031), in `backend/src/main/java/com/example/eligibility/audit/`

**Checkpoint**: All four user stories are independently functional.

---

## Phase 7: Polish & Cross-Cutting Concerns

- [ ] T127 [P] Run the full quickstart.md validation and record the results in `docs/validation-log.md`
- [ ] T128 [P] Verify SC-001 (3s p95 search), SC-002 (15s p90 agent), and SC-003 (5s p95 benefit) under the assumed load, recording measurements in `docs/performance-baseline.md`
- [ ] T129 Sweep `output_config.effort` across `low`/`medium`/`high` against the eval set and record the chosen value with its rationale in `docs/effort-sweep.md` (research item 3) — prior-model defaults do not transfer
- [ ] T130 [P] Expand the eval datasets in `backend/src/test/resources/evals/` toward real inquiry *shapes* using synthetic members, addressing risk R-3 — thin datasets make green eval runs weak evidence
- [ ] T131 [P] Create `CLAUDE.md` at the repository root with runtime guidance for AI agents; it must not contradict the constitution
- [ ] T132 [P] Document the local development workflow in `README.md`, linking quickstart.md
- [ ] T133 Verify coverage has not regressed and wire the gate into `.github/workflows/ci.yml` (Principle III)
- [ ] T134 Run a security review of PHI handling, authorization, and secret management across all four stories, recording findings in `docs/security-review.md`
- [ ] T135 [P] Confirm no dependency lacks written justification in plan.md § Complexity Tracking (Principle I)
- [ ] T136 Resolve `TODO(PROJECT_NAME)` in `.specify/memory/constitution.md` and align the Java group id, as a PATCH constitution amendment

### Blocked on the organization, not on engineering

These are tracked here so they are not mistaken for engineering work that someone forgot:

- [ ] T137 Capture the pre-feature baselines for SC-017 (average handling time) and SC-018 (mis-quote escalation rate) into `docs/pre-feature-baselines.md` **before rollout** — without them both criteria are permanently unverifiable
- [ ] T138 Confirm the signed BAA with Anthropic and zero-data-retention configuration in `docs/decisions/phi-deployment-gate.md` before any real member data is used (risk R-1) — organizational lead time; start it now, not at the end
- [X] T139 Decide whether the beta tool-runner dependency is acceptable on a regulated serving path, or switch to the manual loop — record the decision in `docs/decisions/tool-runner-beta.md` (risk R-4) — decide before T080 begins, not after
- [ ] T140 Confirm the assumed scale (500 concurrent reps, 20 inquiries/second, ~5M membership) in `docs/decisions/scale-assumptions.md` before capacity work

---

## Dependencies & Execution Order

### Phase dependencies

- **Setup (Phase 1)**: no dependencies
- **Foundational (Phase 2)**: depends on Setup — **blocks every user story**
- **US1 (Phase 3)**: depends on Foundational
- **US2 (Phase 4)**: depends on Foundational; reuses `DeterminationEngine` from US1 (T050). Buildable in parallel with US1 only if T050 lands first — that shared path is what FR-003 requires, so it is a real dependency and not an artefact of sequencing
- **US3 (Phase 5)**: depends on Foundational. Independent of US1/US2 for the write path; trace assembly (T101) is richer once US2 exists
- **US4 (Phase 6)**: depends on Foundational and on US1's `DeterminationEngine` (T050) and search endpoint (T055)
- **Polish (Phase 7)**: depends on the stories in scope

### Within each story

- Value types before entities; entities before services; services before endpoints; backend before the frontend that calls it
- Test ordering is the author's choice (Principle III) — except the ArchUnit rules, which belong early
- Complete a story before starting the next priority, unless staffing allows genuine parallelism

### Parallel opportunities

- **Setup**: T003–T008 and T011–T012 in parallel
- **Foundational**: T013–T017 in parallel; T029–T032 in parallel; T025–T027 in parallel
- **US1**: T035–T040 and T045 in parallel; T046–T048 in parallel; T051–T052 in parallel
- **US2**: T062–T064, T068, T073 in parallel; T077–T078 in parallel; T088–T089 in parallel
- **US3**: T091, T092, T096 in parallel
- **US4**: T104–T108, T112, T114, T115 in parallel
- With multiple developers: after Phase 2, one can take US3 (audit) while another takes US1, since they
  share only the foundational write path

## Parallel Example: User Story 1

```bash
# Domain unit tests — independent files, no shared state
Task: "Unit-test Coverage.isActiveOn truth table in backend/src/test/java/com/example/eligibility/domain/CoverageActiveOnTest.java"
Task: "Unit-test SearchCriteria sufficiency in backend/src/test/java/com/example/eligibility/domain/SearchCriteriaSufficiencyTest.java"
Task: "Unit-test DeterminationEngine across all six FR-004 outcomes in backend/src/test/java/com/example/eligibility/domain/DeterminationEngineTest.java"
Task: "Unit-test empty-reference rejection in backend/src/test/java/com/example/eligibility/domain/DeterminationReferencesTest.java"

# Domain entities — different files
Task: "Create Member entity in backend/src/main/java/com/example/eligibility/domain/model/Member.java"
Task: "Create Coverage entity in backend/src/main/java/com/example/eligibility/domain/model/Coverage.java"
Task: "Create Payer and SearchCriteria in backend/src/main/java/com/example/eligibility/domain/model/"

# FHIR mappers — different files
Task: "Implement PatientMapper in backend/src/main/java/com/example/eligibility/fhir/mapping/PatientMapper.java"
Task: "Implement CoverageMapper in backend/src/main/java/com/example/eligibility/fhir/mapping/CoverageMapper.java"
```

---

## Implementation Strategy

### MVP first (User Story 1 only)

1. Phase 1: Setup (T001–T012)
2. Phase 2: Foundational (T013–T034) — **blocks everything**
3. Phase 3: User Story 1 (T035–T061)
4. **Stop and validate**: quickstart.md scenarios 1–3 and 11
5. Demo-ready — reps can answer the most common question they receive

MVP is 61 tasks. It ships a deterministic, audited, source-cited coverage answer with no model in the
path at all — which is also why it is a safe thing to put in front of reps first.

### Incremental delivery

1. Setup + Foundational → foundation ready
2. **+ US1** → Query Mode → validate → demo (**MVP**)
3. **+ US3** → auditable → **required before any real member data**
4. **+ US2** → Agent Mode → validate against eval thresholds → demo
5. **+ US4** → benefit detail → validate amount fidelity → demo

Note this reorders US3 ahead of US2 in *delivery* while leaving its P3 priority intact. Priority
reflects user-facing value; delivery order reflects the compliance gate. Shipping Agent Mode to
production before the audit trail is reviewable would put an unauditable non-deterministic system in
front of PHI.

### Parallel team strategy

After Phase 2 and T050:

- **Developer A**: US1 remainder (T051–T061)
- **Developer B**: US3 (T091–T103) — shares only the foundational write path
- **Developer C**: US2 (T062–T090) once T050 lands
- **Developer D**: US4 (T104–T126) once T050 and T055 land

---

## Notes

- `[P]` means different files with no dependency on incomplete work
- Every task names an exact file path so it can be executed without further context
- Commit after each task or logical group
- Any bug fix adds a regression test that fails before the fix (Principle III)
- Any change to a prompt, tool schema, tool description, or model configuration re-runs the eval suite
  and reports before/after numbers (Principle IV) — tool *descriptions* are contract, not commentary
- Adding a tool that is not `read-only` requires a constitution amendment; Principle VI is
  NON-NEGOTIABLE and cannot be waived per-feature
