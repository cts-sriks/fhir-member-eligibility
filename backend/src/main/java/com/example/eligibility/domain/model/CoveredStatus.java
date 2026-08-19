package com.example.eligibility.domain.model;

/**
 * Whether the plan covers a specific service.
 *
 * <p>{@link #NOT_COVERED} is distinct from benefit detail being unavailable (FR-025): the first is a
 * definite answer the member can act on, the second is an absence of information.
 */
public enum CoveredStatus {
  COVERED,
  NOT_COVERED,
  UNDETERMINED
}
