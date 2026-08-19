package com.example.eligibility.domain.model.ids;

import java.util.UUID;

/** Correlates an inquiry across logs, trace, and audit record. */
public record InquiryId(UUID value) {
  public InquiryId {
    if (value == null) {
      throw new IllegalArgumentException("InquiryId must not be null");
    }
  }

  public static InquiryId generate() {
    return new InquiryId(UUID.randomUUID());
  }

  @Override
  public String toString() {
    return value.toString();
  }
}
