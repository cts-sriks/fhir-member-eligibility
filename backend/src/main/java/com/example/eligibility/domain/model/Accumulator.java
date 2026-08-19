package com.example.eligibility.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Objects;

/**
 * A point-in-time balance against a plan limit.
 *
 * <p>This is where the FR-024 tension resolves. FHIR records the limit ({@code allowedMoney}) and the
 * amount consumed ({@code usedMoney}); it does not store a remainder. A literal reading of "never
 * compute a financial amount" would therefore make "deductible remaining" unimplementable.
 *
 * <p>The distinction drawn here: subtracting two recorded, same-currency amounts is a definitional
 * operation with no estimation in it, and is safe <em>provided both inputs are displayed alongside
 * it</em>. What stays forbidden is any figure requiring assumptions the source does not contain —
 * notably a member's total responsibility for a service, which needs a negotiated rate that is out of
 * scope (FR-028).
 *
 * @param asOf reported separately from the coverage as-of time, because balances lag (FR-023)
 */
public record Accumulator(
    AccumulatorType type,
    AccumulatorScope scope,
    PlanYear planYear,
    MonetaryAmount allowed,
    MonetaryAmount used,
    Instant asOf) {

  public Accumulator {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(scope, "scope");
    Objects.requireNonNull(planYear, "planYear");
    Objects.requireNonNull(allowed, "allowed");
    Objects.requireNonNull(used, "used");
    Objects.requireNonNull(asOf, "asOf");
  }

  /**
   * The remainder, derived. The only computation permitted anywhere in this feature.
   *
   * <p>Produces a {@link Provenance#DERIVED} amount only when both inputs are present and share a
   * currency; otherwise the result is <em>unavailable</em>, never zero. Callers must display it
   * together with {@link #allowed()} and {@link #used()} — a derived figure shown alone is
   * indistinguishable from a recorded one, which is precisely the FR-024 violation being avoided.
   *
   * <p>Over-applied claims can make the raw subtraction negative. That is clamped to zero rather than
   * shown as a negative remainder, but since the clamp is itself a derivation the unclamped inputs
   * stay visible, so nothing is concealed.
   */
  public MonetaryAmount remaining() {
    if (allowed.amount().isEmpty() || used.amount().isEmpty()) {
      return MonetaryAmount.notRecorded();
    }
    Currency allowedCurrency = allowed.currency().orElseThrow();
    if (!allowedCurrency.equals(used.currency().orElseThrow())) {
      // Mixed currencies cannot be subtracted, and inventing a conversion rate would be a fabricated
      // figure of exactly the kind FR-024 exists to prevent.
      return MonetaryAmount.notRecorded();
    }
    BigDecimal difference = allowed.amount().orElseThrow().subtract(used.amount().orElseThrow());
    return MonetaryAmount.derived(difference.max(BigDecimal.ZERO), allowedCurrency);
  }

  /** Whether this accumulator governs the plan year containing the given date (FR-027). */
  public boolean appliesTo(LocalDate date) {
    return planYear.contains(date);
  }
}
