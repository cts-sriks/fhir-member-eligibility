package com.example.eligibility.domain.model;

/**
 * Yes, no, or not recorded.
 *
 * <p>Used for prior-authorization requirement. A {@code boolean} cannot express "the source does not
 * say", and defaulting an unrecorded value to {@code false} would tell a representative that no prior
 * authorization is needed when nobody knows.
 */
public enum Trilean {
  YES,
  NO,
  UNKNOWN
}
