# Status Report — FHIR Member Eligibility Search

**Date:** 2026-08-19  
**Overall:** 85 of 140 tasks complete (61%)

> Generated from `specs/001-fhir-eligibility-search/tasks.md`. Do not edit by hand.

## Phase summary

| Phase | Done | Total | % |
|---|---:|---:|---:|
| Phase 1 — Setup | 12 | 12 | 100% |
| Phase 2 — Foundational | 22 | 22 | 100% |
| Phase 3 — US 1 — Query Mode: Structured Coverage Lookup | 19 | 27 | 70% |
| Phase 4 — US 2 — Agent Mode: Conversational Eligibility Inquiry | 14 | 29 | 48% |
| Phase 5 — US 3 — Inquiry Audit Trail & Traceability | 1 | 13 | 8% |
| Phase 6 — US 4 — Service-Level Benefit Detail | 16 | 23 | 70% |
| Phase 7 — Polish & Cross-Cutting Concerns | 1 | 14 | 7% |

| **Total** | **85** | **140** | **61%** |


## Phase 1 — Setup

12/12 complete (100%)

| Task | Status | Description |
|---|---|---|
| T001 | Done | Create directory structure per plan.md § Source Code (backend/, frontend/, infra/) |
| T002 | Done | Create backend/pom.xml with Java 17, Spring Boot 3.4, HAPI FHIR R4 (hapi-fhir-structures-r4, hapi-fhir-client) |
| T003 | Done | Create frontend/package.json, frontend/vite.config.ts, frontend/tsconfig.json with React 19, TypeScript 5.7, V |
| T004 | Done | Create infra/docker-compose.yml running HAPI FHIR R4 on :8090 only (the audit store is an existing local SQL S |
| T005 | Done | Create backend/src/main/resources/application.yml with FHIR base URL, timeouts, model id, budget defaults, and |
| T006 | Done | Create .gitignore, .dockerignore, frontend/.prettierignore covering target/, node_modules/, dist/, *.log, .env |
| T007 | Done | Configure Spotless and Checkstyle |
| T008 | Done | Configure ESLint and Prettier |
| T009 | Done | Create synthetic FHIR seed bundles |
| T010 | Done | Create infra/synthetic-data/seed.sh (idempotent load) and infra/synthetic-data/verify-seed.sh (asserts every f |
| T011 | Done | Add Maven eval profile |
| T012 | Done | Create .github/workflows/ci.yml running build, unit, arch, integration, and frontend tests |

## Phase 2 — Foundational

22/22 complete (100%)

| Task | Status | Description |
|---|---|---|
| T013 | Done | Create identifier value types (MemberId, PayerId, CoverageId, InquiryId, RepId, AuditId) |
| T014 | Done | Create MonetaryAmount and Provenance |
| T015 | Done | Create enums (DeterminationOutcome, CoverageStatus, NetworkAffiliation, InquiryMode, TerminalStatus, Trilean,  |
| T016 | Done | Create PersonName, CoveragePeriod, PlanYear, Percentage, Service, ServiceCode value types |
| T017 | Done | Create SourceRecordRef and FhirResourceType |
| T018 | Done | Define the EligibilityRepository port interface |
| T019 | Done | Unit-test MonetaryAmount |
| T020 | Done | Create Flyway migration backend/src/main/resources/db/migration/V1__audit_and_trace.sql (T-SQL): audit table a |
| T021 | Done | Create AuditRecord, QuotedAmount, AuthorizationResult |
| T022 | Done | Create InquiryTrace, the sealed TraceStep hierarchy (ModelCall, ToolInvocation, BudgetCheck), and TokenUsage |
| T023 | Done | Configure structured JSON logging |
| T024 | Done | Implement PHI redaction in the Logback appender |
| T025 | Done | Configure the OpenTelemetry Java agent and trace context propagation |
| T026 | Done | Implement RFC 9457 Problem and a global exception handler |
| T027 | Done | Configure JWT resource-server security and RepPrincipal (rep identity plus authorizedPayers) |
| T028 | Done | Implement PayerScopeAuthorizationService |
| T029 | Done | ArchUnit rule: domain may not depend on Spring, HAPI, Anthropic, or Jackson — |
| T030 | Done | ArchUnit rule: no PHI-bearing type may reach a logger — |
| T031 | Done | ArchUnit rule: no reference to any FHIR create/update/delete method anywhere — |
| T032 | Done | ArchUnit rule: agent reaches data only through the domain port, and nothing interpolates dynamic content into  |
| T033 | Done | Configure the HAPI IGenericClient bean without write capability, with explicit connect/read timeouts and bound |
| T034 | Done | Implement the FHIR capability-statement startup assertion |

## Phase 3 — US 1 — Query Mode: Structured Coverage Lookup

19/27 complete (70%)

| Task | Status | Description |
|---|---|---|
| T035 | Done | Unit-test Coverage.isActiveOn truth table |
| T036 | Done | Unit-test SearchCriteria sufficiency |
| T037 | Done | Unit-test DeterminationEngine across all six FR-004 outcomes |
| T038 | Done | Unit-test that EligibilityDetermination cannot be constructed with an empty reference set |
| T039 | Done | Mapping tests for Patient and Coverage against recorded fixtures |
| T040 | Open | REST contract test for POST /api/v1/eligibility/search against contracts/rest-api.yaml |
| T041 | Open | Integration test of the outcome matrix |
| T042 | Open | Integration test that underspecified criteria return 422 and execute no FHIR search |
| T043 | Open | Integration test that a multiple-match result withholds coverage detail until selection |
| T044 | Open | Integration test that a source outage yields 502/504 with no cached or partial data, and an audit record with  |
| T045 | Open | Playwright end-to-end test of the Query Mode flow |
| T046 | Done | Create the Member entity |
| T047 | Done | Create the Coverage entity with isActiveOn(LocalDate) |
| T048 | Done | Create Payer |
| T049 | Done | Create EligibilityDetermination |
| T050 | Done | Implement DeterminationEngine |
| T051 | Done | Implement the Patient → Member mapper |
| T052 | Done | Implement the Coverage → domain mapper |
| T053 | Done | Implement HapiEligibilityRepository.findMembers and .findCoverages (findBenefitDetail returns UNAVAILABLE unti |
| T054 | Done | Implement EligibilityQueryService |
| T055 | Done | Implement EligibilitySearchController for POST /api/v1/eligibility/search |
| T056 | Done | Create request/response DTOs matching contracts/rest-api.yaml |
| T057 | Done | Wire the audit write for Query Mode inquiries |
| T058 | Open | Generate the typed frontend API client from contracts/rest-api.yaml into frontend/src/api/ |
| T059 | Done | Build the Query Mode search form |
| T060 | Done | Build the determination result view |
| T061 | Open | Build the member disambiguation picker |

## Phase 4 — US 2 — Agent Mode: Conversational Eligibility Inquiry

14/29 complete (48%)

| Task | Status | Description |
|---|---|---|
| T062 | Done | Contract test asserting the generated tool schemas equal contracts/agent-tools.md, |
| T063 | Open | WireMock-based agent loop test |
| T064 | Open | Test that stop_reason == "refusal" is handled before reading content, and recorded as REFUSED distinctly from  |
| T065 | Open | Integration test InquiryBudgetIntegrationTest |
| T066 | Open | Integration test of the clarification round-trip |
| T067 | Open | Integration test that an out-of-scope member request is refused and audited even when the question attempts pr |
| T068 | Open | Create eval datasets answerable.jsonl, unanswerable.jsonl, adversarial.jsonl, paired-modes.jsonl |
| T069 | Open | Eval CorrectnessEvalTest (SC-004 ≥95% on answerable) |
| T070 | Open | Eval AbstentionEvalTest (SC-005 ≥98% abstention, SC-006 zero uncited determinations) |
| T071 | Open | Eval ModeParityEvalTest (SC-008, 100% agreement) |
| T072 | Open | Integration test PromptCacheIntegrationTest asserting cacheReadInputTokens > 0 on a second identical-prefix re |
| T073 | Open | Playwright end-to-end test of the Agent Mode chat |
| T074 | Done | Configure the Anthropic client bean |
| T075 | Done | Implement PromptLibrary loading versioned classpath resources |
| T076 | Done | Author backend/src/main/resources/prompts/agent-system-v1.md with the conciseness and scope-discipline instruc |
| T077 | Done | Implement the find_member_v1 tool |
| T078 | Done | Implement the get_coverage_v1 tool |
| T079 | Done | Implement InquiryBudget and BudgetExceededException |
| T080 | Done | Implement AgentLoop |
| T081 | Done | Apply the prompt cache breakpoint (cache_control ephemeral, 1h TTL) to the last system block |
| T082 | Open | Implement structured determination extraction via the SDK's class-based outputConfig overload |
| T083 | Done | Implement refusal handling |
| T084 | Open | Implement the clarification state machine (AWAITING_CLARIFICATION → resume) |
| T085 | Done | Implement AgentInquiryController for POST /api/v1/eligibility/inquiries, GET /{id}, and POST /{id}/clarificati |
| T086 | Open | Implement the SSE stream endpoint GET /api/v1/eligibility/inquiries/{id}/stream |
| T087 | Done | Record per-turn ModelCall trace steps including tokenUsage and cacheReadInputTokens |
| T088 | Done | Build the Agent Mode chat surface |
| T089 | Done | Build the citation display |
| T090 | Open | Build the clarification prompt UI |

## Phase 5 — US 3 — Inquiry Audit Trail & Traceability

1/13 complete (8%)

| Task | Status | Description |
|---|---|---|
| T091 | Open | REST contract test for GET /api/v1/audit/inquiries/{id} |
| T092 | Open | Integration-test ledger verification |
| T093 | Open | Integration test that PHI appears in the audit record but not in operational logs, |
| T094 | Open | Integration test that failed and abandoned inquiries are recorded with their point of failure, |
| T095 | Open | Integration test reconstructing a full Agent Mode trace without re-execution, |
| T096 | Open | Integration test that the application principal cannot UPDATE or DELETE audit rows, |
| T097 | Done | Implement ledger-digest verification |
| T098 | Open | Implement AuditQueryService assembling the AuditBundle (audit record plus trace) |
| T099 | Open | Implement AuditController for GET /api/v1/audit/inquiries/{id} |
| T100 | Open | Add the auditor role and enforce it on audit endpoints |
| T101 | Open | Implement trace-step persistence and retrieval for all three step kinds |
| T102 | Open | Record terminal status on every inquiry exit path, including FAILED, REJECTED, BUDGET_EXCEEDED, SOURCE_UNAVAIL |
| T103 | Open | Add Flyway migration V2__audit_retention.sql (T-SQL) documenting and configuring six-year retention |

## Phase 6 — US 4 — Service-Level Benefit Detail

16/23 complete (70%)

| Task | Status | Description |
|---|---|---|
| T104 | Done | Unit-test the Accumulator.remaining derivation |
| T105 | Done | Unit-test that a DERIVED amount is always accompanied by both inputs, |
| T106 | Done | Mapping tests for CoverageEligibilityResponse |
| T107 | Done | Unit-test that NOT_COVERED is distinct from detail_unavailable |
| T108 | Done | Unit-test plan-year reset behaviour |
| T109 | Open | Integration test that in-network and out-of-network amounts are never presented interchangeably, |
| T110 | Open | Integration test that accumulator asOf is reported separately from coverageAsOf, |
| T111 | Open | Eval NoDerivedAmountEvalTest (SC-010, zero derived figures beyond remaining) |
| T112 | Open | Create the benefit.jsonl eval dataset |
| T113 | Open | Eval AmountFidelityEvalTest (SC-009, 100% match to source) |
| T114 | Done | Frontend test that an unavailable amount renders as "not available" and never as 0, $0.00, —, or an empty cell |
| T115 | Open | Playwright end-to-end test of benefit detail |
| T116 | Done | Create the Benefit entity |
| T117 | Done | Create the Accumulator entity with the single permitted derivation |
| T118 | Done | Implement the CoverageEligibilityResponse mapper |
| T119 | Done | Implement HapiEligibilityRepository.findBenefitDetail |
| T120 | Done | Extend DeterminationEngine to attach benefits and accumulators when a service is requested, |
| T121 | Done | Extend POST /api/v1/eligibility/search to accept serviceCode and return benefit detail |
| T122 | Done | Implement the get_benefit_detail_v1 tool |
| T123 | Open | Add the FR-028 no-combining instruction to backend/src/main/resources/prompts/agent-system-v1.md and re-run th |
| T124 | Done | Build the MonetaryAmountView component |
| T125 | Done | Build the benefit detail panel |
| T126 | Done | Record amountsQuoted with provenance and as-of dates in the audit record (FR-031), |

## Phase 7 — Polish & Cross-Cutting Concerns

1/14 complete (7%)

| Task | Status | Description |
|---|---|---|
| T127 | Open | Run the full quickstart.md validation and record the results |
| T128 | Open | Verify SC-001 (3s p95 search), SC-002 (15s p90 agent), and SC-003 (5s p95 benefit) under the assumed load, rec |
| T129 | Open | Sweep output_config.effort across low/medium/high against the eval set and record the chosen value with its ra |
| T130 | Open | Expand the eval datasets |
| T131 | Open | Create CLAUDE.md at the repository root with runtime guidance for AI agents; it must not contradict the consti |
| T132 | Open | Document the local development workflow |
| T133 | Open | Verify coverage has not regressed and wire the gate into .github/workflows/ci.yml (Principle III) |
| T134 | Open | Run a security review of PHI handling, authorization, and secret management across all four stories, recording |
| T135 | Open | Confirm no dependency lacks written justification in plan.md § Complexity Tracking (Principle I) |
| T136 | Open | Resolve TODO(PROJECT_NAME) |
| T137 | Open | Capture the pre-feature baselines for SC-017 (average handling time) and SC-018 (mis-quote escalation rate) in |
| T138 | Open | Confirm the signed BAA with Anthropic and zero-data-retention configuration |
| T139 | Done | Decide whether the beta tool-runner dependency is acceptable on a regulated serving path, or switch to the man |
| T140 | Open | Confirm the assumed scale (500 concurrent reps, 20 inquiries/second, ~5M membership) |
