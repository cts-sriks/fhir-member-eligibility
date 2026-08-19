<!--
SYNC IMPACT REPORT
==================
Version change: (unversioned scaffold) → 1.0.0
Bump rationale: Initial ratification. The prior file was the unmodified core template with
every [PLACEHOLDER] intact, so no principles were removed or redefined.

Modified principles: none (no prior principles existed to rename or revise)

Added sections:
  - Core Principles I–VII (7 principles, per project decision)
      I.   Simplicity & YAGNI (NON-NEGOTIABLE)
      II.  Observability by Default (NON-NEGOTIABLE)
      III. Tested Behavior, Flexible Order
      IV.  Evaluation-Driven Agent Behavior
      V.   Explicit Tool & Prompt Contracts
      VI.  Bounded Autonomy & Human Authority
      VII. Cost & Latency Accountability
  - Operational Constraints (was [SECTION_2_NAME])
  - Development Workflow (was [SECTION_3_NAME])
  - Governance (populated)

Removed sections: none

Template layers applied: core (constitution-template, sha256 ce75495…). No project override,
preset, or extension layer was present at resolution time.

Deferred items / TODOs:
  - TODO(PROJECT_NAME): The formal project name is not yet chosen. The title uses the working
    name "Agentic AI Application". Replace it (and this TODO) once the name is settled; that is
    a PATCH amendment.
-->

# Agentic AI Application Constitution

TODO(PROJECT_NAME): "Agentic AI Application" is a working title. Replace with the formal
project name when chosen.

## Core Principles

### I. Simplicity & YAGNI (NON-NEGOTIABLE)

Build only what a current, named requirement demands. Speculative abstraction is prohibited.

- Every new dependency, service, layer, or configuration surface MUST be justified in writing
  in the feature's `plan.md` Complexity Tracking section. Unjustified additions MUST be
  rejected at review.
- Prefer one obvious implementation over a configurable one. When two designs satisfy the same
  requirement, the design with fewer moving parts wins.
- Abstractions MUST have at least two concrete in-repo callers before being introduced.

Rationale: agentic systems accrue accidental complexity unusually fast — prompt variants, tool
wrappers, retry layers, caches. Each added element multiplies both the failure surface and the
cost of reasoning about non-deterministic behavior.

### II. Observability by Default (NON-NEGOTIABLE)

Every agent run, model call, and tool invocation MUST emit a structured record.

- Records MUST include: inputs, outputs, model identifier, token counts, latency, and terminal
  status.
- Logs MUST be structured (JSON or equivalent) and correlated by a run identifier that spans
  the entire agent loop, including nested sub-agent calls.
- Failures MUST be reproducible from logs alone. A reader MUST be able to reconstruct the exact
  prompt and tool sequence that produced a bad outcome without re-running the system.
- Secrets and end-user PII MUST be redacted at the logging boundary, never in post-processing.

Rationale: non-deterministic systems cannot be debugged by reading source code. The trace is
the primary debugging artifact, so it is a deliverable rather than an afterthought.

### III. Tested Behavior, Flexible Order

Every change MUST ship with tests covering its behavior. Writing tests first is encouraged but
NOT mandated; ordering is the author's choice.

- Coverage MUST NOT regress. A change that lowers coverage MUST either add tests or carry a
  documented exemption approved at review.
- Deterministic logic — parsing, routing, state transitions, cost arithmetic, retry policy —
  MUST have unit tests that make no model calls.
- Every bug fix MUST include a regression test that fails before the fix and passes after.

Rationale: the enforceable outcome is tested behavior, not the ritual of test ordering.
Mandating order adds process friction without improving the artifact.

### IV. Evaluation-Driven Agent Behavior

Model- and prompt-dependent behavior MUST be validated by an eval suite with recorded pass
thresholds. Unit tests alone are insufficient evidence.

- Any change to a prompt, model selection, tool description, or agent control flow MUST report
  eval results from before and after the change.
- Eval suites MUST include adversarial and degenerate cases: refusals, malformed tool calls,
  ambiguous input, and prompt injection attempts.
- Lowering any eval threshold MUST be explicitly approved and recorded with rationale.

Rationale: unit tests confirm that code paths execute; only evals confirm the agent still does
its job after a prompt or model change.

### V. Explicit Tool & Prompt Contracts

The interface exposed to a model is a public API and MUST be treated as one.

- Every tool MUST have a versioned schema declaring its name, typed parameters, error modes,
  and side-effect classification: read-only, mutating, or irreversible.
- Prompts and prompt templates MUST live in version control as reviewable artifacts. Inline
  string concatenation at call sites is prohibited.
- Breaking a tool schema or prompt contract MUST follow semantic versioning and ship with a
  documented migration note.

Rationale: undocumented drift in a tool description or prompt changes agent behavior silently,
with no compiler or type checker to catch it.

### VI. Bounded Autonomy & Human Authority

- Agents MUST NOT take irreversible or outward-facing actions — deletion, payment, messaging
  third parties, production writes — without explicit human confirmation or a durable, scoped
  authorization recorded in configuration.
- Mutating and irreversible tools (classified per Principle V) MUST be gated by enforced policy
  rather than by convention or prompt instruction alone.
- Authorization is scoped. Approval for one action or context MUST NOT be treated as blanket
  approval for later ones.
- Agents MUST report what they actually did, including failures and skipped steps. Reporting
  partial success as success is a defect, not a rounding error.

Rationale: autonomy without enforced bounds converts an ordinary bug into an incident with
external consequences.

### VII. Cost & Latency Accountability

- Every agent workflow MUST declare a token and wall-clock budget. Exceeding it MUST surface as
  a first-class error, never as a silent overrun.
- Per-run token spend and latency MUST be recorded (Principle II) and reviewable in aggregate.
- Performance and cost optimization MUST be driven by recorded measurements, never by
  speculation about where the cost sits.

Rationale: agentic cost scales with loop depth and retry behavior, both of which are easy to
hide from a caller who only sees the final answer.

## Operational Constraints

- **Model selection**: default to the most capable current Claude models. Model identifiers
  MUST be pinned explicitly in configuration; production paths MUST NOT depend on floating
  aliases. Any model change MUST pass the Principle IV eval gate.
- **Secrets**: API keys and credentials MUST be supplied via environment variables or a secret
  manager. They MUST NOT be committed, logged, or embedded in prompts.
- **Data handling**: end-user data sent to a model provider MUST be minimized to what the task
  requires. Retention and redaction rules MUST be documented per data class.
- **External calls**: every network call MUST have an explicit timeout and a defined failure
  behavior. Unbounded retries are prohibited; retry policy MUST be bounded and logged.
- **Dependencies**: prefer the standard library and dependencies already present
  (Principle I). New dependencies require written justification and a license check.

## Development Workflow

- Feature work follows the Spec Kit flow: `/speckit-specify` → `/speckit-plan` →
  `/speckit-tasks` → `/speckit-implement`. Implementation MUST NOT begin before `tasks.md`
  exists for the feature.
- Every change is reviewed before merge. Review MUST verify: constitution compliance, tests
  present (III), evals run when model-facing behavior changed (IV), and structured logging
  present on new execution paths (II).
- Quality gates that MUST pass before merge: build succeeds; linters clean; test suite green;
  coverage not regressed; declared eval thresholds met.
- A failing gate blocks merge. Bypassing a gate requires a recorded exemption naming the
  approver and the reason.
- Complexity admitted against Principle I MUST be recorded in the feature's `plan.md`
  Complexity Tracking section, not left to reviewer memory.

## Governance

- This constitution supersedes conflicting practices, conventions, and habits. Where any other
  document or prior decision conflicts with it, this constitution governs.
- Amendments MUST be proposed as a change to this file, include rationale, and be approved by
  the project maintainer before merge.
- Versioning policy: **MAJOR** for removal or backward-incompatible redefinition of a principle
  or governance rule; **MINOR** for a new principle or materially expanded guidance; **PATCH**
  for clarifications, wording, and non-semantic refinements.
- Every amendment MUST update the version line and the Last Amended date, and MUST record a
  Sync Impact Report as an HTML comment at the top of this file.
- Compliance review: all PRs and reviews MUST verify compliance with the principles above.
  Reviewers MUST cite the principle number when requesting a change on constitutional grounds.
- Principles marked NON-NEGOTIABLE MUST NOT be waived per-feature. Changing one requires a
  MAJOR amendment.
- Runtime development guidance for AI agents belongs in `CLAUDE.md` at the repository root.
  That file MUST NOT contradict this constitution; where it does, this constitution wins.

**Version**: 1.0.0 | **Ratified**: 2026-08-17 | **Last Amended**: 2026-08-17
