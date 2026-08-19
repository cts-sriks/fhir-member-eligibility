package com.example.eligibility.audit.trace;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * One recorded step in an inquiry's execution (Principle II).
 *
 * <p>Sealed so the set of step kinds is closed and a reader of a trace knows the vocabulary is
 * complete. Consumers use {@code instanceof} patterns rather than an exhaustive {@code switch},
 * because pattern matching for {@code switch} is not final until Java 21 and this project targets 17.
 * The practical cost: adding a fourth kind will not fail the build at every consumer, so each
 * dispatch site ends in a branch that throws rather than silently ignoring the unknown case.
 *
 * <p><strong>Every implementation must be PHI-free.</strong> Traces are diagnostic and are read by
 * engineers; member data belongs in the audit record (FR-032). Where a step needs to reference input,
 * it records a redacted summary — never the value.
 */
public sealed interface TraceStep permits TraceStep.ModelCall, TraceStep.ToolInvocation, TraceStep.BudgetCheck {

  Instant occurredAt();

  /** A single call to the model. */
  record ModelCall(
      Instant occurredAt,
      String model,
      String effort,
      String stopReason,
      TokenUsage usage,
      Duration elapsed)
      implements TraceStep {

    public ModelCall {
      Objects.requireNonNull(occurredAt, "occurredAt");
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(effort, "effort");
      Objects.requireNonNull(stopReason, "stopReason");
      Objects.requireNonNull(usage, "usage");
      Objects.requireNonNull(elapsed, "elapsed");
    }
  }

  /**
   * A single tool invocation.
   *
   * @param inputSummary a redacted description of what was asked for — never the criteria themselves
   * @param toolVersion the versioned tool name, so a trace read months later says which contract ran
   */
  record ToolInvocation(
      Instant occurredAt,
      String toolVersion,
      String inputSummary,
      String outcome,
      Duration elapsed,
      Optional<String> errorCode)
      implements TraceStep {

    public ToolInvocation {
      Objects.requireNonNull(occurredAt, "occurredAt");
      Objects.requireNonNull(toolVersion, "toolVersion");
      Objects.requireNonNull(inputSummary, "inputSummary");
      Objects.requireNonNull(outcome, "outcome");
      Objects.requireNonNull(elapsed, "elapsed");
      Objects.requireNonNull(errorCode, "errorCode");
    }
  }

  /**
   * A between-turn budget check (FR-020).
   *
   * <p>Recorded even when it passes. A budget that stopped an inquiry is obvious after the fact; a
   * budget that was nearly exhausted on every successful run is the signal that it is mis-sized, and
   * that is only visible if the passing checks are recorded too.
   */
  record BudgetCheck(
      Instant occurredAt, long remainingTokens, Duration remainingWallClock, int remainingIterations, boolean permitted)
      implements TraceStep {

    public BudgetCheck {
      Objects.requireNonNull(occurredAt, "occurredAt");
      Objects.requireNonNull(remainingWallClock, "remainingWallClock");
    }
  }
}
