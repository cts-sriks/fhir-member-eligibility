package com.example.eligibility.security;

/**
 * The representative is not authorized for the payer that owns the requested member (FR-035).
 *
 * <p>Carries no member data. The message becomes an RFC 9457 {@code Problem} body, and a rejection
 * that discloses the identity it just refused to disclose defeats its own purpose.
 */
public class OutOfScopeException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public OutOfScopeException(String message) {
    super(message);
  }
}
