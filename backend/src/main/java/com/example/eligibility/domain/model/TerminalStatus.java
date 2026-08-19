package com.example.eligibility.domain.model;

/**
 * How an inquiry ended.
 *
 * <p>{@link #REFUSED} and {@link #ABSTAINED} are deliberately separate. A refusal is an API-level
 * safety decline returning HTTP 200 with empty or partial content; an abstention is the agent
 * correctly declining to guess from insufficient data. Merging them would make SC-005 — the
 * abstention rate — unmeasurable.
 */
public enum TerminalStatus {
  /** A determination was produced. */
  COMPLETED,
  /** The agent declined to answer because the data could not support one (FR-013). */
  ABSTAINED,
  /** The per-inquiry budget was exhausted (FR-020). Partial work is not an answer. */
  BUDGET_EXCEEDED,
  /** The eligibility repository was unreachable or timed out (FR-036). */
  SOURCE_UNAVAILABLE,
  /** The model declined the request at the safety layer. */
  REFUSED,
  /** The member was outside the representative's authorized payer scope (FR-035). */
  UNAUTHORIZED,
  /** Any other failure. Recorded with its point of failure (FR-034). */
  FAILED
}
