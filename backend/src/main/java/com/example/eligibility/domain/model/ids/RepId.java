package com.example.eligibility.domain.model.ids;

/** Authenticated representative, from the identity provider. */
public record RepId(String value) {
  public RepId {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("RepId must not be blank");
    }
    value = value.trim();
  }
}
