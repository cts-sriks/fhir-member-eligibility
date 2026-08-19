package com.example.eligibility.agent.tools;

import com.example.eligibility.security.RepPrincipal;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * One tool exposed to the model, per {@code contracts/agent-tools.md}.
 *
 * <h2>Why the principal is a parameter</h2>
 *
 * <p>{@link #invoke} takes the authenticated {@link RepPrincipal} explicitly. That is the whole reason
 * this interface exists instead of the SDK's annotated-class tools: the runner instantiates those from
 * the model's JSON, so the only way to reach them with an authorization scope is ambient mutable state.
 * Passing it as an argument makes the compiler enforce what a {@code ThreadLocal} would merely hope for —
 * see {@code docs/decisions/tool-runner-beta.md}.
 *
 * <p><strong>Authorization is enforced inside {@link #invoke}</strong> (contracts Rule 1), never by
 * prompt instruction. No amount of persuasion in a member's question widens a representative's scope,
 * because the scope is not an input the model can reach.
 *
 * <p><strong>The audit write is not a tool's job</strong> (contracts Rule 3). Each tool returns the
 * source records it touched; the inquiry service folds them into the single audit record FR-030 requires.
 * Tools writing their own records would produce several partial ones per inquiry and would make Agent
 * Mode audit differently from Query Mode — which {@code AgentBoundaryArchTest} forbids by keeping the
 * agent package away from the audit writer entirely.
 */
public interface AgentTool {

  /** The wire name the model calls, e.g. {@code find_member_v1}. Versioned: a breaking change gets v2. */
  String name();

  /**
   * The description the model reads, verbatim from contracts/agent-tools.md.
   *
   * <p>This is part of the tool's contract, not documentation. Editing it changes model behaviour and
   * needs the same eval gate as a schema change (Principle IV), which is why
   * {@code ToolSchemaContractTest} asserts it against the contract document.
   */
  String description();

  /** The JSON Schema for {@code input_schema}, matching the contract document exactly. */
  JsonNode inputSchema();

  /**
   * Execute the tool.
   *
   * @param input the model's arguments, already parsed. Never string-matched: this model family varies
   *     its JSON escaping, so the raw serialized form is not safe to inspect.
   * @param principal the authenticated representative, for the authorization check inside
   * @return the JSON payload returned to the model, and the records touched
   */
  ToolResult invoke(JsonNode input, RepPrincipal principal);
}
