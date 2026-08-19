package com.example.eligibility.agent.tools;

import com.example.eligibility.domain.model.SourceRecordRef;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * What a tool hands back: a JSON payload for the model, the records it touched, and whether it failed.
 *
 * @param payload the JSON the model sees, shaped by contracts/agent-tools.md
 * @param references the source records behind the payload. These flow into the determination's citation
 *     set — a tool result with no references cannot support a determination (SC-007)
 * @param isError maps to {@code tool_result.is_error}. An error is returned <em>to the model</em> rather
 *     than thrown, so the agent can abstain gracefully instead of the turn dying. A source failure must
 *     still never become a determination: the correct end state is an explicit error to the
 *     representative, not a hedged answer (FR-036)
 * @param outcome the contract's outcome vocabulary, kept alongside the payload so the loop can reason
 *     about what happened without re-parsing the JSON it just produced
 */
public record ToolResult(String payload, Set<SourceRecordRef> references, boolean isError, ToolOutcome outcome) {

  public ToolResult {
    Objects.requireNonNull(payload, "payload");
    references = Set.copyOf(Objects.requireNonNullElse(references, Set.<SourceRecordRef>of()));
  }

  public static ToolResult ok(String payload, Set<SourceRecordRef> references, ToolOutcome outcome) {
    return new ToolResult(payload, references, false, outcome);
  }

  /**
   * A tool failure the model is told about.
   *
   * <p>Carries no references, because a failed retrieval touched nothing it can cite. Carries no outcome
   * either: the contract's outcomes are all *answers*, and a failure is the absence of one.
   */
  public static ToolResult error(String message) {
    return new ToolResult(message, new LinkedHashSet<>(), true, null);
  }
}
