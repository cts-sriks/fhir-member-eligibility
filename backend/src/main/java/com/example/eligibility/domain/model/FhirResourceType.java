package com.example.eligibility.domain.model;

/**
 * The source resource kinds this feature reads.
 *
 * <p>Named as an enum rather than a free string so a citation cannot reference a resource type the
 * feature never touches — which would be a fabricated provenance claim.
 */
public enum FhirResourceType {
  PATIENT,
  COVERAGE,
  COVERAGE_ELIGIBILITY_RESPONSE,
  ORGANIZATION,
  INSURANCE_PLAN
}
