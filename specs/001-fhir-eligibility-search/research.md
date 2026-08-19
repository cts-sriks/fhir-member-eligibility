# Phase 0 Research: FHIR Member Eligibility Search

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md) | **Date**: 2026-08-17

All Technical Context unknowns are resolved. Anthropic API specifics below were verified against the
bundled `claude-api` reference rather than written from recall — several of the author's initial
assumptions were wrong and are recorded as rejected alternatives so the same mistakes aren't
reintroduced.

---

## 1. FHIR resource mapping for eligibility and benefits

**Decision**: FHIR **R4 (4.0.1)**. Coverage status reads from `Coverage`; member identity from
`Patient`; benefit detail from `CoverageEligibilityResponse.insurance.item.benefit`.

| Spec concept | FHIR resource | Key elements |
|---|---|---|
| Member (FR-007) | `Patient` | `identifier`, `name`, `birthDate`, `gender` |
| Coverage status (FR-001, FR-010) | `Coverage` | `status`, `period.start`/`.end`, `payor`, `class`, `subscriber`, `relationship`, `order` |
| Payer | `Organization` | `identifier`, `name` |
| Plan | `InsurancePlan` | `identifier`, `name`, `network` |
| Benefit detail (FR-021) | `CoverageEligibilityResponse` | `insurance.item.benefit[].type`, `.allowedMoney`, `.usedMoney`; `item.authorizationRequired`; `item.network` |
| Coverage precedence (FR-026) | `Coverage.order` | Lower value = higher precedence |

**Rationale**: R4 is what the payer implementation guides (CARIN Blue Button, Da Vinci PDex) target,
and `CoverageEligibilityRequest`/`Response` is the FHIR-native successor to the X12 270/271 eligibility
inquiry that payer staff already reason about. Critically, `benefit.allowedMoney` / `benefit.usedMoney`
*is* the accumulator mechanism — there is no need to invent a representation for deductible-remaining.

**Alternatives considered**: **R5** — rejected; payer IGs and HAPI tooling still center on R4, and R5
brings no eligibility-specific gain here. **Raw X12 270/271** — rejected; the feature is specified as
FHIR, and EDI parsing would add a dependency for no benefit. **Reading accumulators from
`ExplanationOfBenefit`** — rejected; that would mean summing claims ourselves, which is precisely the
derived-figure computation FR-024 forbids.

---

## 2. The `remaining` derivation — reconciling FR-024 with FHIR's data model

**Decision**: Present `remaining` **only** when both `allowedMoney` and `usedMoney` are present and
share a currency; display both inputs alongside it; label it as computed from those two recorded
values. If either input is absent, report `remaining` as **unavailable** — never zero. Never compute a
member's total responsibility for a service.

**Rationale**: FHIR stores the limit and the consumed amount, not the remainder, so a literal reading
of FR-024 ("MUST NOT compute... a financial amount absent from the source") would make FR-021's
"deductible remaining" unimplementable. The distinction that resolves it: subtracting two recorded,
same-currency amounts is a *definitional* operation with no estimation in it, whereas "what you'll owe
for this MRI" requires a negotiated rate that is out of scope. The first is safe when both inputs are
shown; the second is exactly the fabrication FR-028 exists to prevent.

**Alternatives considered**: **Never show `remaining`** — rejected as it strips the most useful field
from FR-021, but it is the conservative fallback if the spec author disagrees (flagged in
[plan.md](./plan.md) § Requirement tension). **Show `remaining` alone without its inputs** — rejected;
an unlabelled derived figure is indistinguishable from a recorded one, which defeats FR-024's intent.

---

## 3. Model selection and pinning

**Decision**: Pin **`claude-opus-5`**. Tune latency and cost with `output_config.effort`, starting at
the API default `high` and sweeping toward `medium`/`low` against the eval set.

**Rationale**: This corrects the author's initial choice. The draft pinned `claude-sonnet-5` for
latency, with `claude-opus-5` reserved for offline eval grading. That is a cost/capability downgrade
the user never asked for, and model tier is the organization's decision — the reference is explicit
that one should not substitute a smaller model to save cost on the caller's behalf. Effort is the
correct lever for the SC-002 latency target, and `low`/`medium` are unusually strong on this model.

**`claude-fable-5` is excluded outright.** It requires 30-day data retention and is unavailable under
zero data retention; every request from a zero-retention organization returns HTTP 400. Since the PHI
posture below depends on zero retention, Fable cannot be used here at all — worth recording, because
"use the most capable model" would otherwise point at it.

**Alternatives considered**: **`claude-sonnet-5`** — viable if the organization explicitly chooses it
after seeing eval and latency numbers; the plan does not choose it for them. **`claude-haiku-4-5`** —
rejected; a 200K context and lower capability tier for determinations that carry financial consequence
is the wrong trade. **Floating alias** — rejected by constitution Operational Constraints.

---

## 4. PHI posture — zero data retention and BAA

**Decision**: Development, testing, and evaluation run **exclusively** against synthetic data on a
containerized HAPI FHIR server. Production use against real member data is **blocked** as a deployment
precondition on: a signed BAA with Anthropic, and zero data retention configured on the account.

**Rationale**: Anthropic API direct means prompt content leaves the organization's network boundary,
which makes the BAA and retention configuration a compliance gate rather than an implementation task.
Two things make the gate cheap to hold: nothing in this feature requires real PHI to build or verify,
and `claude-opus-5` carries no minimum-retention requirement, so zero retention is available on the
pinned model.

Data minimization is enforced in code, not by policy note: the agent receives only a member's
identifier, name, birth date, coverage status/period, and the requested benefit lines. Full FHIR
resources are never serialized into a prompt.

**Alternatives considered**: **Amazon Bedrock or Vertex AI** — both keep inference inside an existing
cloud BAA and remove the Anthropic-BAA gate entirely; the user chose direct API, and this plan follows
that decision rather than quietly substituting. Worth revisiting if the BAA proves slow. **Synthetic
data in production** — nonsensical. **Redacting PHI before the prompt** — rejected; eligibility cannot
be determined without member identity, so redaction would break the feature.

**Open item for the organization, not for implementation**: the BAA and retention configuration are
recorded as risk R-1 below.

---

## 5. Anthropic Java SDK and the agent loop

**Decision**: `com.anthropic:anthropic-java:2.34.0`, client via `AnthropicOkHttpClient.fromEnv()`.
Use the SDK's **Tool Runner** (`client.beta().messages().toolRunner(...)`) for the agent loop, with the
`InquiryBudget` check and audit write performed per iteration of the returned `Iterable<BetaMessage>`.

**Rationale**: The reference is explicit that the tool runner is the default for custom-tool agents and
that "I need control" is rarely a reason to hand-write the loop — per-turn interception, approval
gating, and result modification are all available without one. Our three needs (budget check between
turns, audit write per tool invocation, authorization enforcement) map onto the tool implementations
plus the per-message loop body.

**Two caveats recorded honestly**:

1. The Java tool runner is **beta** and requires `.putAdditionalHeader("anthropic-beta",
   "structured-outputs-2025-11-13")`. Taking a beta dependency on the serving path of a regulated
   workload is a real decision. If the organization rejects it, the manual loop
   (`stop_reason == "tool_use"` → execute → append `tool_result` → repeat) is the fallback and costs
   perhaps a day; the domain layer and tool contracts are unaffected either way.
2. Tools are declared as annotated classes implementing `Supplier<String>` with
   `@JsonClassDescription` / `@JsonPropertyDescription`. Schema generation is therefore driven by
   Jackson annotations, which is why the tool contracts in
   [contracts/agent-tools.md](./contracts/agent-tools.md) are specified as schemas rather than as Java
   signatures — the annotations must be kept in sync with that document.

**Alternatives considered**: **Manual loop from the start** — rejected as the default per the
reference, but retained as the documented fallback. **Managed Agents** — rejected; it hosts the agent
loop and a tool-execution sandbox on Anthropic infrastructure, which is the wrong shape for tools that
must run inside our network against our FHIR server and enforce our authorization. **Claude Agent
SDK** — rejected; it is a coding-agent harness, not an API tool-loop library.

---

## 6. Thinking, effort, and sampling parameters

**Decision**: Leave adaptive thinking on (the default on `claude-opus-5`). Set
`output_config.effort` explicitly. Set no sampling parameters at all.

**Rationale**: Three corrections to the author's assumptions, each of which would have produced an
HTTP 400 or a silent behavior change:

| Assumption | Reality on `claude-opus-5` |
|---|---|
| `thinking.budget_tokens` bounds reasoning spend | **Removed — returns 400.** Depth is controlled by `output_config.effort` |
| `temperature` set low for determinism | **Removed — returns 400.** Steer by prompt only |
| Omitting `thinking` means thinking is off | **Thinking is ON by default.** `{type: "adaptive"}` is equivalent |

The last one matters for `max_tokens`: it caps thinking **plus** response text together, so a value
sized around the answer alone truncates mid-response. Budget it for both.

Disabling thinking is available only at effort `high` or below, and carries two documented failure
modes on this model — tool calls occasionally emitted as visible text (the call silently never runs)
and `<thinking>` tags leaking into output. We therefore **do not disable thinking**; if latency
pressure appears, the response is to lower effort, which is both safer and cheaper.

**Alternatives considered**: **`thinking: disabled` + `effort: low`** for the fastest path — rejected;
a tool call that silently doesn't execute is intolerable in an agent whose entire job is retrieving
records, and it would surface as a fabricated-looking answer. **`effort: xhigh`/`max`** — rejected as a
starting point; recommended for coding and agentic work generally, but this agent has a three-tool
surface and a 15-second p90 target, and lower effort scopes work to what was asked.

---

## 7. Prompt caching strategy

**Decision**: One `cache_control: {type: "ephemeral", ttl: "1h"}` breakpoint on the last system text
block, which caches the tool schemas and system prompt together. Nothing dynamic may appear above it.

**Rationale**: Caching is a prefix match over rendered bytes in the order `tools` → `system` →
`messages`, so a breakpoint on the final system block covers both. Our system prompt and three tool
schemas are byte-stable across every inquiry, and the per-inquiry question goes in `messages` below the
breakpoint — close to an ideal shape. `claude-opus-5` lowers the minimum cacheable prefix to **512
tokens** (from 1024), so even a modest system prompt caches. Reads cost ~0.1× and a 1-hour TTL survives
gaps between calls in a call center's quieter periods.

This yields a hard architectural rule that also happens to serve PHI containment: **no member data, no
timestamp, no correlation ID, and no rep identity may be interpolated into the system prompt.** Any of
those would invalidate the cache on every request *and* place PHI in the most-cached, longest-lived
part of the request. The two concerns point the same direction, so an ArchUnit rule forbidding dynamic
interpolation into `PromptLibrary` output enforces both at once.

Verification is not optional: `usage.cacheReadInputTokens()` is asserted non-zero in an integration
test, because a silent invalidator produces no error — only a cost increase nobody notices.

**Alternatives considered**: **Default 5-minute TTL** — rejected; writes cost 1.25× at 5m versus 2× at
1h, but a 1-hour entry survives idle gaps and this prefix is reused across every rep, so reads dominate
easily. **Caching per-conversation history** — deferred; worth adding for multi-turn Agent Mode once
turn counts are measured, and it needs a breakpoint on the last content block of the newest turn.

---

## 8. Refusal handling versus abstention — two different things

**Decision**: Handle `stop_reason == "refusal"` as a distinct outcome from the agent's own abstention,
before reading any response content. Do not enable server-side fallbacks.

**Rationale**: These are easy to conflate and must not be:

- **Abstention** (FR-013, SC-006) is the agent correctly saying "I cannot determine this from the
  available records." It is a successful inquiry with an `INDETERMINATE` determination.
- **Refusal** is an API-level safety decline: HTTP 200, `stop_reason: "refusal"`, `content` empty or
  partially streamed, with a `stop_details` category. Code that reads `content().get(0)`
  unconditionally breaks on it.

`claude-opus-5` carries elevated cybersecurity safeguards, so refusal is unlikely for eligibility
questions — but a rep can type anything, including a prompt-injection attempt (scenario US2-8), and the
handler must not crash or, worse, present an empty response as a determination. A refusal is recorded
as a failed inquiry per FR-034 and surfaced as an explicit error.

Fallbacks are not enabled: re-running a declined eligibility question on a second model adds a model to
the compliance surface for a refusal class that shouldn't occur here. Revisit only if refusals show up
in practice.

**Alternatives considered**: **`fallbacks: "default"`** — the reference recommends opting in generally,
and it is the right default for open-domain workloads; rejected here because the benefit is near-zero
for this domain and each additional model is another BAA-scoped path.

---

## 9. Grounding and abstention enforcement

**Decision**: Grounding is enforced **structurally**, not by prompt instruction. A determination
carries typed references to the `Patient`, `Coverage`, and (when applicable) benefit records that
produced it; a determination whose reference set is empty cannot be constructed. The agent's free text
is rendered alongside those references, never in place of them.

**Rationale**: SC-007 demands *zero* determinations unsupported by a cited record. A prompt saying
"always cite your sources" cannot deliver zero — it delivers a high rate. Making the unsupported state
unrepresentable in the domain model delivers zero by construction. Prompting still matters for answer
quality and abstention phrasing, but it is not what enforces the invariant.

For Agent Mode this means the final answer is assembled from a structured determination object rather
than parsed out of prose. The SDK's class-based structured-output overload
(`.outputConfig(Determination.class)`, which derives the schema from the POJO and returns a typed
`.text()`) is the mechanism, with the eval suite verifying that the typed object's references match
what the tools actually returned that turn.

**Alternatives considered**: **Prompt-only grounding with an LLM judge** — rejected as the primary
mechanism for the reason above; retained as an eval-time check. **Post-hoc regex citation extraction
from prose** — rejected; brittle and it validates format rather than provenance.

---

## 10. Prompt tuning for this model's documented behavior

**Decision**: The Agent Mode system prompt includes an explicit conciseness instruction and a
scope-discipline instruction, and contains **no** self-verification instruction.

**Rationale**: Three documented `claude-opus-5` behaviors map directly onto a rep on a live phone call:

- **Longer responses by default.** Effort does *not* reliably shorten visible output — prompting does.
  A rep needs "Active through 2026-12-31, $40 copay," not three paragraphs.
- **Self-verification without being asked.** Instructions telling it to double-check cause
  over-verification with no capability gain. The correct action is to *delete* such instructions, and
  the same applies to harness-level verification steps.
- **Scope expansion.** It may add unrequested steps. A scope-discipline instruction reduces this to
  near zero.

**Alternatives considered**: **Verification instructions for safety**, given the domain — rejected;
this inverts the usual self-check best practice, and on this model the instruction actively hurts.
Correctness is enforced by the structural grounding in item 9 and the eval thresholds, not by asking
the model to check itself. **Lowering effort to shorten output** — rejected; documented not to work
reliably, and it trades reasoning quality for a length change prompting achieves directly.

---

## 11. HAPI FHIR client and mapping isolation

**Decision**: HAPI `IGenericClient` constructed **read-only** — no `create`, `update`, or `delete` code
path exists. All FHIR types stay inside the `fhir` package; `domain` never imports `org.hl7.fhir`,
enforced by ArchUnit.

**Rationale**: FR-018's read-only guarantee is strongest when there is no write method to gate. Keeping
HAPI types out of `domain` is what lets the determination engine be unit-tested with plain objects and
what keeps FHIR's optionality (nearly every element is nullable) from leaking into determination logic
as defensive null checks — that translation is the adapter's job.

**Alternatives considered**: **HAPI types throughout** — rejected; couples determination logic to a
wire format and makes the FR-004 truth table awkward to test. **Generated client from the capability
statement** — rejected as premature for one known server.

---

## 12. Testing and evaluation strategy

**Decision**: Testcontainers for HAPI FHIR and SQL Server; WireMock for the Anthropic API in all
non-eval tests; ArchUnit for boundary and PHI-logging rules; JUnit-parameterized eval suite over JSONL
datasets, tagged `eval` and excluded from the default build.

**Rationale**: Each covers a failure mode the others cannot, which is why four test dependencies are
justified in the plan's Complexity Tracking rather than trimmed. WireMock matters most for cost
discipline: without it, every CI run spends real tokens, and Principle VII makes that a defect rather
than an annoyance. The eval suite is what SC-004 through SC-011 are actually measured by, and tagging
it keeps ordinary CI fast while making prompt and model changes report before/after numbers.

Datasets: `answerable.jsonl`, `unanswerable.jsonl`, `benefit.jsonl`, `adversarial.jsonl`, and
`paired-modes.jsonl` (the last verifies FR-003 by construction).

**Alternatives considered**: **Mocking the HAPI client instead of running a server** — rejected; FHIR
mapping is the most likely defect class here and mocks would hide exactly those bugs. **Recording live
Anthropic responses as fixtures** — rejected as the primary approach; it freezes model behavior and
would make the eval suite blind to the regressions it exists to catch.

---

## 13. Token accounting

**Decision**: `client.messages().countTokens(...)` for all token measurement. Never a third-party
tokenizer.

**Rationale**: `tiktoken` is OpenAI's tokenizer and undercounts Claude tokens by roughly 15–20% on
prose and considerably more on structured text — the exact shape of our tool schemas and FHIR-derived
JSON. Since FR-020's budget is denominated in tokens and Principle VII requires recorded spend, a
systematically wrong count would make both unreliable. Counts are model-specific, so the pinned model
ID is passed on every call.

---

## 14. Audit store — SQL Server, and why the application must not be `sa`

**Decision**: Microsoft SQL Server for audit records and inquiry traces, targeting an existing local
instance on `localhost:1433` in development. **Two database principals**: a migration principal with DDL
rights, and an application principal granted `INSERT`/`SELECT` and explicitly `DENY`-ed `UPDATE` and
`DELETE` on the audit tables.

**Rationale**: This replaces the draft's PostgreSQL choice at the user's direction — the organization
already runs SQL Server locally, and standing up a second engine for one append-only table would be a
dependency without a justification (Principle I). Flyway supports SQL Server via `flyway-sqlserver`, and
nothing in the audit schema needs a PostgreSQL-specific feature.

**The two-principal split is not hygiene, it is the requirement.** FR-030 through FR-034 and the
tamper-evidence chain all rest on audit rows being unmodifiable after insert, and that is enforced by
database grants rather than application code (data-model.md § AuditRecord). In SQL Server, `DENY` has
**no effect on members of the `sysadmin` role** — so an application connected as `sa` can update or
delete audit history despite the grants, and the hash chain then attests only to what the writer chose
to record. A compliance reviewer reading such a trail would be relying on a guarantee that does not
exist.

Development therefore uses `sa` for provisioning and Flyway migrations only, and a dedicated
low-privilege login for the application itself. The immutability test (T096) must run as the application
login; run as `sa` it would pass while proving nothing.

**Alternatives considered**: **Keep PostgreSQL in a container** — rejected; the user has SQL Server
locally and a second engine earns nothing here. **Single principal with application-level append-only
enforcement** — rejected; that moves the guarantee into the code that is being audited, which is the
arrangement the separate datastore exists to avoid. **Audit rows as FHIR `AuditEvent` in HAPI** —
already rejected in plan.md Complexity Tracking for the same reason.

**Two implementation consequences** worth recording rather than discovering:

- SQL Server has no `JSONB`. Trace payloads are `NVARCHAR(MAX)` with `CHECK (ISJSON(col) = 1)`, so
  validity is asserted rather than typed.
- `MSSQLServerContainer` requires accepting the image EULA, which must be set explicitly in CI.

### Resolved empirically against the target instance (2026-08-17)

Probed rather than assumed. `localhost:1433` is **SQL Server 2022 Express, 16.0.1190.2 RTM**
(`LTIN522294\SQLEXPRESS`), auth mode **MIXED**, `sa` enabled. A scratch database confirmed all three
capabilities the design depends on:

| Capability | Result |
|---|---|
| `LEDGER = ON (APPEND_ONLY = ON)` | **Supported** |
| `CHECK (ISJSON(col) = 1)` | Supported |
| System-versioned temporal tables | Supported |

**Revised decision: the audit table is an append-only ledger table, and the hand-rolled hash chain is
dropped.** This is strictly better than the `DENY`-based design and simpler (Principle I):

- **Append-only ledger tables reject `UPDATE` and `DELETE` at the engine level, regardless of
  permissions** — including for `sysadmin`. That converts risk R-7 from a live hazard into a
  defence-in-depth concern: an application mistakenly connected as `sa` still cannot rewrite audit
  history. `DENY UPDATE, DELETE` is retained anyway, because two independent mechanisms are cheap here.
- Ledger digests give cryptographic tamper evidence natively, so `AuditHashChain` (T097) is replaced by
  `sys.database_ledger_blocks` verification.

**Verified end to end against the live instance**, not reasoned about:

| Attempt (as **sysadmin**) | Result |
|---|---|
| `UPDATE audit.audit_record` | Rejected — `Msg 37359, Updates are not allowed for the append only Ledger table`. Notably **not catchable** by `TRY/CATCH`; it is raised at bind time |
| `DELETE FROM audit.audit_record` | Rejected — same error |
| Row present after both attempts | Yes |
| `DROP TABLE audit.audit_record` | Table **retained**, renamed `MSSQL_DroppedLedgerTable_audit_record_<guid>`, row still readable |
| Malformed JSON insert | Rejected by the `ISJSON` check (err 547) |
| Invalid `outcome` value insert | Rejected by the `CHECK` constraint (err 547) |

The `DROP` result is stronger than expected and corrects an earlier draft of this section, which claimed
a sysadmin `DROP` would be "detectable, not preventable". SQL Server **retains** dropped ledger tables
specifically to preserve tamper evidence, so ledger history cannot be made to disappear by dropping the
table.

**The honest remaining limit**: in-database verification protects against tampering by anyone who cannot
also rewrite ledger metadata. Defence against a determined rogue DBA additionally requires automatic
digest storage on an immutable external endpoint — a production deployment concern, not an
implementation task.

**Practical consequence for development**: because dropped ledger tables are retained, resetting the
dev audit store with `DROP TABLE` leaves `MSSQL_DroppedLedgerTable_*` artefacts behind and the next
`CREATE` succeeds alongside them. The correct reset is `DROP DATABASE eligibility_audit` and re-run
provisioning.

**Express edition is fine for development and unsuitable for production**, and the reason is not
performance: Express caps a database at **10 GB** and ships no SQL Server Agent. Against the assumed
20 inquiries/second and six-year retention, the audit store is on the order of billions of rows, so
production needs Standard or better plus an external scheduler for retention. Recorded as risk R-8.

---

## 15. Java 17 rather than 21

**Decision**: Target Java 17 (LTS).

**Rationale**: The draft plan specified Java 21 on the general principle of taking the newest LTS. The
target environment turned out to ship JDK 17.0.8.1 with no 21 installed, and Spring Boot 3.4 supports
17 as its minimum — so 21 bought nothing this feature uses and would have blocked every build until
someone installed a second JDK.

Nothing in the design depends on a 21-only feature. Records (16+), sealed types (17), and text blocks
(15+) all remain available.

**The one real cost**: pattern matching for `switch` is preview in 17 and final only in 21. The sealed
`TraceStep` hierarchy is therefore consumed with `instanceof` patterns rather than an exhaustive
`switch`, which loses compiler-checked exhaustiveness — adding a fourth step kind will not fail the
build. A default branch that throws is used instead so the gap surfaces at runtime rather than
silently.

**Alternatives considered**: **Install JDK 21** — reasonable, and still open if the organization
standardises on it; rejected as a precondition because it blocks work for no design benefit.
**Java 11** — rejected; Spring Boot 3.x requires 17.

---

## Risks

| # | Risk | Impact | Mitigation |
|---|---|---|---|
| **R-1** | BAA and zero-retention configuration not in place when the feature is otherwise ready | Cannot go live; blocks value delivery, not development | Development needs no real PHI, so build proceeds in parallel. Start the BAA process now — it is organizational lead time, not engineering work |
| **R-2** | Accumulator balances in the repository lag real time; a rep quotes a stale deductible | Member relies on a wrong figure | FR-023 discloses the as-of date with every quoted amount; SC-011 makes it a measurable requirement |
| **R-3** | Eval set too small or unrepresentative, so SC-004–SC-011 pass while real accuracy is worse | False confidence in a financial-quote path | Datasets built from real inquiry *shapes* (with synthetic members), sized before the P4 benefit story lands; adversarial set included from the start |
| **R-4** | Java tool-runner beta dependency rejected for a regulated production path | Rework of the agent loop | Fallback is the manual loop; domain layer and tool contracts unaffected. Decide before the P2 story starts, not after |
| **R-5** | SC-017/SC-018 baselines never captured, leaving both criteria unverifiable | Cannot demonstrate the business outcome | Flagged in the spec checklist; capture average handling time and mis-quote escalation rate before rollout |
| **R-6** | Prompt-cache silently invalidated by a future edit that interpolates dynamic content | Cost and latency regression with no error | ArchUnit rule plus an integration test asserting `cacheReadInputTokens() > 0` on the second identical request |
| **R-7** | Application connects to the audit store as `sa` (or any sysadmin login) | **Largely mitigated** by the append-only ledger table, which blocks `UPDATE`/`DELETE` at the engine level even for sysadmin. Residual risk is a `DROP`, which is detectable but not preventable | Ledger append-only table (T020) plus retained `DENY UPDATE, DELETE`; dedicated low-privilege application login; T096 runs as that login |
| **R-8** | Express edition caps a database at 10 GB and has no SQL Server Agent | Audit store cannot hold six years of records at the assumed volume; retention cannot be scheduled in-engine | Fine for development. Production requires Standard or better and an external retention scheduler — size it against the confirmed figures from T140 |

## Resolved unknowns

Every `NEEDS CLARIFICATION` from Technical Context is closed: language and runtime (Java 21 / Spring
Boot), dependencies (item 5), storage (items 1 and 11), testing (item 12), target platform, project
type, performance goals (spec SC-001–SC-003), constraints (items 3, 4, 6, 7), and scale — the last
carried forward as a **documented assumption** (500 concurrent reps, 20 inquiries/second, ~5M
membership) that shapes infrastructure sizing but not design, and should be confirmed before capacity
work.
