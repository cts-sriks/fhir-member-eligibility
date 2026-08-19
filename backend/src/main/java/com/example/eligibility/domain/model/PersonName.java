package com.example.eligibility.domain.model;

import java.util.List;
import java.util.Objects;

/** A member's name. PHI — never log an instance; the redacting appender is the backstop, not the plan. */
public record PersonName(String family, List<String> given) {
  public PersonName {
    if (family == null || family.isBlank()) {
      throw new IllegalArgumentException("family name must not be blank");
    }
    family = family.trim();
    given = List.copyOf(Objects.requireNonNullElse(given, List.<String>of()));
  }

  public String display() {
    return given.isEmpty() ? family : String.join(" ", given) + " " + family;
  }

  @Override
  public String toString() {
    return "PersonName[redacted]";
  }
}
