package com.example.eligibility.domain.model;

/**
 * The six outcomes of an eligibility inquiry (FR-004).
 *
 * <p><strong>These must never be collapsed into one another.</strong> Reporting
 * {@link #NO_MEMBER_MATCH} as {@link #COVERAGE_INACTIVE} tells a covered member they have no coverage,
 * with total confidence, and is the most damaging failure mode in this feature. The database
 * constrains this same set, so a mapping bug fails on insert rather than reaching a representative.
 */
public enum DeterminationOutcome {
  /** No member matched the criteria. Emphatically <em>not</em> "not covered". */
  NO_MEMBER_MATCH,
  /** Several members matched. Coverage detail is withheld until one is selected (FR-009). */
  MULTIPLE_MEMBER_MATCH,
  /** The member exists but has no coverage record on file. */
  NO_COVERAGE_ON_RECORD,
  /** Coverage found and active on the evaluated date. */
  COVERAGE_ACTIVE,
  /** Coverage found but not active on the evaluated date. */
  COVERAGE_INACTIVE,
  /** Could not be determined. Requires a stated reason naming what is missing (FR-013). */
  INDETERMINATE
}
