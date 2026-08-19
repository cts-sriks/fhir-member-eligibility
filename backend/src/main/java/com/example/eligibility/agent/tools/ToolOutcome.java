package com.example.eligibility.agent.tools;

/**
 * The outcome vocabulary the tools report back to the model, matching
 * {@code contracts/agent-tools.md} exactly.
 *
 * <p>An enum rather than free strings so a tool cannot invent an outcome the contract does not
 * define. The model is steered by these values, and a typo would be a silent behaviour change no
 * compiler would catch.
 */
public enum ToolOutcome {
  ONE_MATCH("one_match"),
  MULTIPLE_MATCHES("multiple_matches"),
  NO_MATCH("no_match"),
  INSUFFICIENT_CRITERIA("insufficient_criteria"),

  COVERAGE_ACTIVE("coverage_active"),
  COVERAGE_INACTIVE("coverage_inactive"),
  NO_COVERAGE_ON_RECORD("no_coverage_on_record"),

  BENEFIT_FOUND("benefit_found"),
  NOT_COVERED("not_covered"),
  DETAIL_UNAVAILABLE("detail_unavailable"),

  /**
   * The member is outside the representative's authorized payer scope (FR-035).
   *
   * <p>Deliberately returned to the model rather than thrown, so it can tell the representative
   * plainly instead of the turn dying. The payload carries no member data — a refusal that discloses
   * the identity it just declined to disclose has defeated itself.
   */
  UNAUTHORIZED("unauthorized");

  private final String wireValue;

  ToolOutcome(String wireValue) {
    this.wireValue = wireValue;
  }

  /** The exact string in contracts/agent-tools.md. Asserted by the tool schema contract test. */
  public String wireValue() {
    return wireValue;
  }
}
