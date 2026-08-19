package com.example.eligibility.domain.model;

import java.math.BigDecimal;
import java.util.Objects;

/** A coinsurance rate, 0–100 inclusive. */
public record Percentage(BigDecimal value) {
  private static final BigDecimal HUNDRED = new BigDecimal("100");

  public Percentage {
    Objects.requireNonNull(value, "value");
    if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(HUNDRED) > 0) {
      throw new IllegalArgumentException("percentage must be between 0 and 100, got " + value);
    }
  }

  public static Percentage of(int wholePercent) {
    return new Percentage(BigDecimal.valueOf(wholePercent));
  }
}
