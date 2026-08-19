package com.example.eligibility.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * A citation: the specific source record that supports part of a determination (FR-012).
 *
 * <p>These are what make SC-007 — zero determinations unsupported by a cited record — structural. A
 * determination cannot be constructed with an empty set of these.
 */
public record SourceRecordRef(
    FhirResourceType resourceType, String resourceId, Optional<String> versionId, Instant retrievedAt) {

  public SourceRecordRef {
    Objects.requireNonNull(resourceType, "resourceType");
    Objects.requireNonNull(versionId, "versionId");
    Objects.requireNonNull(retrievedAt, "retrievedAt");
    if (resourceId == null || resourceId.isBlank()) {
      throw new IllegalArgumentException("resourceId must not be blank");
    }
    resourceId = resourceId.trim();
  }

  public static SourceRecordRef of(FhirResourceType type, String id, Instant retrievedAt) {
    return new SourceRecordRef(type, id, Optional.empty(), retrievedAt);
  }
}
