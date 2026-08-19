# Decision: manual agent loop, not the SDK tool runner (T139)

**Status**: Decided · **Date**: 2026-08-19 · **Affects**: T080–T083, T087, FR-020, FR-035

plan.md and T080 specified the Anthropic Java SDK's `BetaToolRunner` with the
`structured-outputs-2025-11-13` beta header. T139 was raised to decide whether a beta dependency is
acceptable on a regulated serving path before that landed. It is not — but the beta status turned out to
be the *lesser* reason.

## The deciding reason: the tool runner cannot receive the authenticated principal safely

The Java SDK derives a tool's schema from Jackson annotations on a class implementing
`Supplier<String>`, and **instantiates that class itself, from the model's JSON**:

```java
@JsonClassDescription("Find members matching identifying criteria...")
static class FindMemberV1 implements Supplier<String> {
    @JsonPropertyDescription("The payer-assigned member identifier...")
    public String memberId;
    @Override public String get() { /* ... */ }
}
```

The instance is constructed by the deserializer. It has no constructor arguments, so it cannot be a
Spring bean and cannot be given the `EligibilityRepository`, the `PayerScopeAuthorizationService`, or —
critically — the **authenticated representative's payer scope**.

contracts/agent-tools.md Rule 1 requires authorization to be enforced *inside* `get()`, against that
scope. With a runner-instantiated tool the only way to get it there is a mutable static or a
`ThreadLocal` set by the loop before each turn. That would put the authorization context for a
PHI-bearing, concurrent serving path on ambient mutable state — where a thread handoff, an executor
swap, or a missed `remove()` silently attributes one representative's scope to another
representative's inquiry. FR-035 must not be one `ThreadLocal` leak away from failing, and a leak of
that kind produces no error: it produces an answer, for the wrong person.

A manual loop passes the principal as a method argument. The compiler then enforces what a `ThreadLocal`
only hopes for.

## Supporting reasons

- **Beta surface on a regulated path.** The header is `structured-outputs-2025-11-13`; a beta contract
  can change under a service that must produce identical determinations across releases (FR-003).
- **Budget checks belong between turns.** FR-020 makes the between-turn check the only true stop. The
  runner owns the loop, so the check would have to hook into it rather than be the loop's own condition.
- **Refusal must be handled before reading content** (FR-083/T083). Owning the loop makes
  "inspect `stopReason()` first" a line of code rather than a callback ordering question.
- **Per-turn trace steps** (T087) need `usage()` including `cacheReadInputTokens()` on every turn, which
  is naturally available where the response is.

## What is given up

Roughly forty lines of loop that the SDK would otherwise write: dispatching `tool_use` blocks,
assembling `tool_result` blocks into a single user message, and looping until `end_turn`. That is a real
cost and the reason the runner was specified in the first place. It is worth paying here because every
one of the four requirements above lands *inside* that loop.

Two things the manual loop must get right that the runner would have handled, both covered by
`AgentLoopTest`:

1. **All `tool_result` blocks for one assistant turn go back in a single user message.** Splitting them
   across messages trains the model out of parallel tool calls.
2. **A failed tool returns `tool_result` with `is_error: true`, never a dropped block.** A missing result
   for an issued `tool_use` id is a protocol violation.

## Revisit when

The tool runner reaches GA *and* exposes instance-based tool registration (so a tool can be a Spring
bean with injected collaborators). At that point the deciding reason disappears and the loop is worth
deleting. Until then this decision stands, and T080's "using the SDK tool runner" is superseded.
