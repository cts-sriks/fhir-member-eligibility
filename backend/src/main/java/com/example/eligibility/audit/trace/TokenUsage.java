package com.example.eligibility.audit.trace;

/**
 * Token spend for one model call (Principle VII).
 *
 * <p>{@code cacheReadInputTokens} is recorded deliberately. A silently invalidated prompt cache raises
 * no error — it only shows up as cost and latency that nobody attributes to the change that caused it
 * (risk R-6). Recording it is what makes the integration test assertion possible.
 */
public record TokenUsage(
    long inputTokens, long outputTokens, long cacheReadInputTokens, long cacheCreationInputTokens) {

  public static final TokenUsage NONE = new TokenUsage(0, 0, 0, 0);

  public TokenUsage {
    if (inputTokens < 0 || outputTokens < 0 || cacheReadInputTokens < 0 || cacheCreationInputTokens < 0) {
      throw new IllegalArgumentException("token counts must not be negative");
    }
  }

  /** Total billable tokens for this call, cached reads included. */
  public long total() {
    return inputTokens + outputTokens + cacheReadInputTokens + cacheCreationInputTokens;
  }

  public TokenUsage plus(TokenUsage other) {
    return new TokenUsage(
        inputTokens + other.inputTokens,
        outputTokens + other.outputTokens,
        cacheReadInputTokens + other.cacheReadInputTokens,
        cacheCreationInputTokens + other.cacheCreationInputTokens);
  }
}
