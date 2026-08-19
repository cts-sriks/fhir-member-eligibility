package com.example.eligibility.agent.budget;

import com.example.eligibility.api.BudgetExceededException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * The per-inquiry budget, and the only one of the three layers that actually stops anything (FR-020,
 * Principle VII).
 *
 * <p>The three layers are easy to confuse, so stating them plainly:
 *
 * <ol>
 *   <li>{@code max_tokens} — a hard per-response ceiling the model never sees. Truncates output; does
 *       not stop a loop.
 *   <li>{@code output_config.task_budget} — advisory pacing the model <em>can</em> see, so it wraps up
 *       gracefully. Advisory means exactly that: it does not enforce.
 *   <li>This class — checked between turns. The only true stop.
 * </ol>
 *
 * <p>Mutable and single-threaded by design: one instance belongs to one inquiry on one thread. Sharing
 * one across inquiries would let a busy inquiry exhaust a quiet one's budget.
 */
public final class InquiryBudget {

  private final long maxTokens;
  private final Duration maxWallClock;
  private final int maxIterations;
  private final Instant startedAt;

  private long tokensSpent;
  private int iterations;

  public InquiryBudget(long maxTokens, Duration maxWallClock, int maxIterations, Instant startedAt) {
    if (maxTokens <= 0 || maxIterations <= 0) {
      throw new IllegalArgumentException("budget limits must be positive");
    }
    this.maxTokens = maxTokens;
    this.maxWallClock = Objects.requireNonNull(maxWallClock, "maxWallClock");
    this.maxIterations = maxIterations;
    this.startedAt = Objects.requireNonNull(startedAt, "startedAt");
  }

  /**
   * Check before starting another turn, throwing if any limit is spent.
   *
   * <p>Checked <em>before</em> rather than after, so the budget bounds what we are about to do rather
   * than reporting what we already did. Checking afterwards would allow one final unbounded turn,
   * which on a runaway loop is the expensive one.
   *
   * @param now injected rather than read from the clock, so the wall-clock branch is testable without
   *     sleeping
   */
  public void checkBeforeTurn(Instant now) {
    Objects.requireNonNull(now, "now");

    if (iterations >= maxIterations) {
      throw new BudgetExceededException(
          "inquiry stopped after " + iterations + " agent turns (limit " + maxIterations + ")");
    }
    if (tokensSpent >= maxTokens) {
      throw new BudgetExceededException(
          "inquiry stopped after " + tokensSpent + " tokens (limit " + maxTokens + ")");
    }
    Duration elapsed = Duration.between(startedAt, now);
    if (elapsed.compareTo(maxWallClock) >= 0) {
      throw new BudgetExceededException(
          "inquiry stopped after " + elapsed.toMillis() + "ms (limit " + maxWallClock.toMillis() + "ms)");
    }
  }

  /** Record what a completed turn cost. */
  public void recordTurn(long tokensUsed) {
    if (tokensUsed < 0) {
      throw new IllegalArgumentException("tokensUsed must not be negative");
    }
    iterations++;
    tokensSpent += tokensUsed;
  }

  public long remainingTokens() {
    return Math.max(0, maxTokens - tokensSpent);
  }

  public int remainingIterations() {
    return Math.max(0, maxIterations - iterations);
  }

  public Duration remainingWallClock(Instant now) {
    Duration left = maxWallClock.minus(Duration.between(startedAt, now));
    return left.isNegative() ? Duration.ZERO : left;
  }

  public long tokensSpent() {
    return tokensSpent;
  }

  public int iterations() {
    return iterations;
  }
}
