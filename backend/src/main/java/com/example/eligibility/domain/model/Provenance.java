package com.example.eligibility.domain.model;

/** Whether a monetary figure was read from the source of record or computed from figures that were. */
public enum Provenance {
  /** Read directly from the source. */
  RECORDED,
  /**
   * Computed from recorded values. Must always be displayed alongside its inputs — an unlabelled
   * derived figure is indistinguishable from a recorded one, which defeats FR-024.
   */
  DERIVED
}
