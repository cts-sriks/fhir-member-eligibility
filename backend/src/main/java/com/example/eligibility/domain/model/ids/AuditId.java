package com.example.eligibility.domain.model.ids;

import java.util.UUID;

/** Audit record identifier. */
public record AuditId(UUID value) {
  public AuditId {
    if (value == null) {
      throw new IllegalArgumentException("AuditId must not be null");
    }
  }

  public static AuditId generate() {
    return new AuditId(UUID.randomUUID());
  }

  @Override
  public String toString() {
    return value.toString();
  }
}
