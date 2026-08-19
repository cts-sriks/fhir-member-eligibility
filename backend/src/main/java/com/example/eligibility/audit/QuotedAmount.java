package com.example.eligibility.audit;

import com.example.eligibility.domain.model.MonetaryAmount;
import java.time.Instant;
import java.util.Objects;

/**
 * A figure actually shown to a representative, recorded verbatim (FR-031).
 *
 * <p>Provenance is stored because a later dispute turns on whether a number was read from the source
 * or computed from it. "The system said my deductible remaining was $1,080" is answerable only if the
 * record distinguishes a recorded figure from a derived one and states the balance as-of date.
 *
 * @param asOf the accumulator as-of time, separate from the coverage as-of time (FR-023)
 */
public record QuotedAmount(String label, MonetaryAmount amount, Instant asOf) {
  public QuotedAmount {
    Objects.requireNonNull(amount, "amount");
    Objects.requireNonNull(asOf, "asOf");
    if (label == null || label.isBlank()) {
      throw new IllegalArgumentException("a quoted amount must be labelled");
    }
    label = label.trim();
  }
}
