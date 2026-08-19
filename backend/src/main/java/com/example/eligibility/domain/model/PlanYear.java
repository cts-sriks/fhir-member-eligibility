package com.example.eligibility.domain.model;

import java.time.LocalDate;
import java.util.Objects;

/** The accumulator year. Balances reset at the boundary and are never carried forward (FR-027). */
public record PlanYear(LocalDate start, LocalDate end) {
  public PlanYear {
    Objects.requireNonNull(start, "start");
    Objects.requireNonNull(end, "end");
    if (end.isBefore(start)) {
      throw new IllegalArgumentException("plan year end must not precede start");
    }
  }

  public boolean contains(LocalDate date) {
    return !date.isBefore(start) && !date.isAfter(end);
  }
}
