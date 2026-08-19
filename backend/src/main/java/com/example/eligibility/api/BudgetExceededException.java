package com.example.eligibility.api;

/**
 * The per-inquiry budget was exhausted (FR-020, Principle VII).
 *
 * <p>Thrown by the between-turn budget check, which is the only true stop of the three budget layers.
 * {@code max_tokens} is a hard per-response ceiling the model cannot see, and
 * {@code output_config.task_budget} is advisory pacing it can — neither halts a runaway loop.
 *
 * <p>Whatever partial work exists is discarded rather than returned. A half-finished agent trace
 * presented as a determination is precisely what this requirement forbids.
 */
public class BudgetExceededException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public BudgetExceededException(String message) {
    super(message);
  }
}
