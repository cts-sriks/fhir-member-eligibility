package com.example.eligibility.domain.model.ids;

/**
 * Payer organization identifier.
 *
 * <p>A wrapper rather than a bare {@code String} so that identifiers of different kinds cannot be
 * passed in each other's place. Swapping a member and a coverage identifier is otherwise a silent
 * compile-time-legal error that surfaces as a wrong determination.
 */
public record PayerId(String value) {
  public PayerId {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("PayerId must not be blank");
    }
    value = value.trim();
  }

  @Override
  public String toString() {
    // Identifiers are PHI-adjacent. Never interpolate one into a log line; use the audit record.
    return "PayerId[redacted]";
  }
}
