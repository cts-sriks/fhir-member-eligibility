package com.example.eligibility.domain.model;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

/**
 * The window a coverage is in force.
 *
 * <p>An absent {@code end} means <em>open-ended</em>, not expired. Treating a missing end date as a
 * terminated coverage is an FR-004 defect that reports an actively covered member as uncovered.
 */
public record CoveragePeriod(LocalDate start, Optional<LocalDate> end) {
  public CoveragePeriod {
    Objects.requireNonNull(start, "start");
    Objects.requireNonNull(end, "end");
    if (end.isPresent() && end.get().isBefore(start)) {
      throw new IllegalArgumentException("coverage period end must not precede start");
    }
  }

  public static CoveragePeriod openEnded(LocalDate start) {
    return new CoveragePeriod(start, Optional.empty());
  }

  public static CoveragePeriod closed(LocalDate start, LocalDate end) {
    return new CoveragePeriod(start, Optional.of(end));
  }

  /**
   * Inclusive on both bounds. Coverage effective 2026-01-01 through 2026-12-31 contains both of those
   * dates — an off-by-one here is the highest-consequence bug in the feature.
   */
  public boolean contains(LocalDate date) {
    Objects.requireNonNull(date, "date");
    if (date.isBefore(start)) {
      return false;
    }
    return end.isEmpty() || !date.isAfter(end.get());
  }
}
