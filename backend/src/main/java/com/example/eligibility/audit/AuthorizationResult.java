package com.example.eligibility.audit;

/**
 * Whether the representative was authorized for the member they asked about.
 *
 * <p>A refusal is recorded, not merely rejected (FR-035). An attempt to reach a member outside scope
 * is exactly the event a compliance reviewer needs to see, so the absence of a record would be the
 * failure.
 */
public enum AuthorizationResult {
  GRANTED,
  DENIED_OUT_OF_SCOPE
}
