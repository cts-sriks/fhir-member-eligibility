package com.example.eligibility.domain.model;

import java.util.Objects;

/** A coded procedure or service type, e.g. a CPT code with its system URI. */
public record ServiceCode(String system, String code) {
  public ServiceCode {
    Objects.requireNonNull(system, "system");
    if (code == null || code.isBlank()) {
      throw new IllegalArgumentException("service code must not be blank");
    }
    system = system.trim();
    code = code.trim();
  }
}
