package com.example.eligibility.domain.model;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Objects;
import java.util.Optional;

/**
 * A money value that can be <em>absent</em>, and where absent is not zero.
 *
 * <p>This type exists to make FR-024 enforceable rather than aspirational. The requirement is that an
 * amount the source of record does not hold must be reported as unavailable and never rendered as
 * zero — because a representative who reads {@code $0.00} tells a member the service is free, and the
 * payer is then held to that. A nullable {@code BigDecimal} puts that failure one careless
 * {@code orElse(ZERO)} away; this type has no such method.
 *
 * <p>Three states, all distinct:
 *
 * <ul>
 *   <li>{@link #notRecorded()} — the source holds no figure. Renders as "not available".
 *   <li>{@link #recorded} with {@code ZERO} — the source holds a genuine zero. Renders as {@code $0.00}.
 *   <li>{@link #derived} — computed from two recorded values. Only ever produced by the accumulator
 *       {@code remaining} rule, and must be displayed alongside both of its inputs.
 * </ul>
 *
 * @param amount the value, or empty when the source records none
 * @param currency present exactly when {@code amount} is
 * @param provenance whether the figure was read or computed
 */
public record MonetaryAmount(Optional<BigDecimal> amount, Optional<Currency> currency, Provenance provenance) {

  private static final MonetaryAmount NOT_RECORDED =
      new MonetaryAmount(Optional.empty(), Optional.empty(), Provenance.RECORDED);

  public MonetaryAmount {
    Objects.requireNonNull(amount, "amount");
    Objects.requireNonNull(currency, "currency");
    Objects.requireNonNull(provenance, "provenance");

    if (amount.isPresent() != currency.isPresent()) {
      throw new IllegalArgumentException(
          "amount and currency must both be present or both absent; a bare number is not a money value");
    }
    // A derived figure with nothing in it would be indistinguishable from an unavailable one while
    // still claiming to be a computation. Reject it rather than let it reach a display surface.
    if (provenance == Provenance.DERIVED && amount.isEmpty()) {
      throw new IllegalArgumentException("a DERIVED amount must carry a value");
    }
  }

  /** The source of record holds no figure for this. Never render as zero (FR-024). */
  public static MonetaryAmount notRecorded() {
    return NOT_RECORDED;
  }

  /** A figure read directly from the source of record. */
  public static MonetaryAmount recorded(BigDecimal value, Currency currency) {
    return new MonetaryAmount(
        Optional.of(Objects.requireNonNull(value, "value")),
        Optional.of(Objects.requireNonNull(currency, "currency")),
        Provenance.RECORDED);
  }

  /**
   * A figure computed from recorded values.
   *
   * <p>Reachable only from the accumulator {@code remaining} rule, which is the sole computation
   * permitted anywhere in this feature. Anything else — notably a member's total responsibility for a
   * service — needs a negotiated rate that is out of scope, and is what FR-028 forbids.
   */
  public static MonetaryAmount derived(BigDecimal value, Currency currency) {
    return new MonetaryAmount(
        Optional.of(Objects.requireNonNull(value, "value")),
        Optional.of(Objects.requireNonNull(currency, "currency")),
        Provenance.DERIVED);
  }

  public boolean isAvailable() {
    return amount.isPresent();
  }

  public boolean isDerived() {
    return provenance == Provenance.DERIVED;
  }

  /**
   * True when the source records a genuine zero — distinct from holding no figure at all.
   *
   * <p>Display code needs this distinction: a recorded zero is "$0.00", an unavailable amount is "not
   * available", and collapsing the two is the FR-024 violation this class exists to prevent.
   */
  public boolean isRecordedZero() {
    return amount.map(v -> v.compareTo(BigDecimal.ZERO) == 0).orElse(false);
  }

  @Override
  public String toString() {
    // Deliberately not a currency-formatted value: this is for diagnostics, and a bare number here
    // could be mistaken for something presentable to a representative.
    return isAvailable()
        ? "MonetaryAmount[" + amount.orElseThrow() + " " + currency.orElseThrow() + ", " + provenance + "]"
        : "MonetaryAmount[not recorded]";
  }
}
