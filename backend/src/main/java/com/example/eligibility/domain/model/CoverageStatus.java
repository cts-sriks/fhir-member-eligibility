package com.example.eligibility.domain.model;

/** Coverage status as recorded by the source. Mirrors the FHIR R4 {@code fm-status} value set. */
public enum CoverageStatus {
  ACTIVE,
  CANCELLED,
  DRAFT,
  ENTERED_IN_ERROR
}
