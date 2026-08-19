package com.example.eligibility.domain.model;

/**
 * Which network a coverage or quoted benefit applies to (FR-022).
 *
 * <p>{@link #UNKNOWN} is a real state, not a placeholder: the source frequently omits network, and
 * presenting an out-of-network amount as in-network (or vice versa) misquotes the member.
 */
public enum NetworkAffiliation {
  IN_NETWORK,
  OUT_OF_NETWORK,
  UNKNOWN
}
