package com.example.eligibility.api;

/**
 * The eligibility repository could not be reached (FR-036).
 *
 * <p>Never mapped onto a determination outcome. Reporting an outage as "no member matched" would tell
 * a representative something false about the member, and they would repeat it to a caller.
 */
public class SourceUnavailableException extends RuntimeException {

  private static final long serialVersionUID = 1L;
  private final boolean timedOut;

  public SourceUnavailableException(String message, boolean timedOut, Throwable cause) {
    super(message, cause);
    this.timedOut = timedOut;
  }

  /** Distinguishes a timeout (504) from an unreachable source (502). */
  public boolean timedOut() {
    return timedOut;
  }
}
