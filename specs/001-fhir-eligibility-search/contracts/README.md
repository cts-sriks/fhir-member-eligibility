# Contracts: FHIR Member Eligibility Search

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md)

Three interfaces cross a boundary in this feature, and each is versioned independently.

| Contract | File | Consumer | Versioning |
|---|---|---|---|
| Rep-facing HTTP API | [rest-api.yaml](./rest-api.yaml) | React SPA | OpenAPI `info.version`, semver |
| Agent tool surface | [agent-tools.md](./agent-tools.md) | The model, via the Anthropic API | Per-tool `v<N>` in the tool name |
| FHIR server requirements | [fhir-requirements.md](./fhir-requirements.md) | HAPI FHIR R4 server (consumed, not exposed) | Pinned FHIR version + required capabilities |

## Versioning policy

Constitution Principle V requires versioned schemas with side-effect classification, and semantic
versioning with a migration note for any break.

**REST API.** Additive changes (new optional field, new endpoint) bump minor. Removing or retyping a
field, or tightening validation, bumps major and ships behind a path prefix (`/api/v2/...`) with both
versions live until the SPA has migrated.

**Agent tools.** The version is **in the tool name** (`find_member_v1`), not in a metadata field. This
is deliberate: the model sees the name and nothing else, so a silently changed schema under a stable
name is a change the model cannot perceive but whose behavior shifts. A breaking change means a new
name, both registered during migration, and eval results reported before and after per Principle IV.

A tool's `description` is part of its contract, not commentary. Editing it changes model behavior and
therefore requires the same eval gate as editing its schema.

**FHIR.** The server's capability statement is asserted by a contract test at startup and in CI. An
unmet requirement fails fast at boot rather than surfacing as a null halfway through an inquiry.

## Side-effect classification

Every tool carries one of three classifications. Only the first exists in this codebase:

| Class | Meaning | Gate |
|---|---|---|
| `read-only` | Retrieves data; changes nothing | None beyond authorization |
| `mutating` | Changes state; reversible | Enforced policy gate |
| `irreversible` | Cannot be undone | Explicit human confirmation |

**All three tools are `read-only`, and no `mutating` or `irreversible` tool exists.** The HAPI client is
constructed without write capability, so there is no write path to gate — which is how FR-018 and
Principle VI are enforced structurally rather than by prompt instruction or code review.

## What is deliberately not a contract here

- **The prompts.** They live in `src/main/resources/prompts/*.md` as versioned classpath resources
  (Principle V) rather than in this directory, because they are loaded by the running code and their
  bytes are cache-relevant (see [research.md](../research.md) item 7). They are reviewed like code.
- **The eval datasets.** `src/test/resources/evals/*.jsonl`. They are test fixtures, not an interface.
- **The audit schema.** Internal to the service; Flyway migrations are the record.
