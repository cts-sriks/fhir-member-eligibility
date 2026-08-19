package com.example.eligibility.domain.model;

import com.example.eligibility.domain.model.ids.PayerId;
import java.util.Objects;

/**
 * The organization responsible for a coverage.
 *
 * <p>Also the unit of a representative's authorization scope: a rep is authorized for a set of payers,
 * and a member outside those payers is refused and recorded (FR-029, FR-035).
 */
public record Payer(PayerId payerId, String name) {
  public Payer {
    Objects.requireNonNull(payerId, "payerId");
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("payer name must not be blank");
    }
  }
}
