package com.example.eligibility.fhir.mapping;

/**
 * A source record could not be mapped into the domain.
 *
 * <p>Thrown rather than defaulted, deliberately. A coverage whose period failed to parse, or a patient
 * with no usable birth date, cannot produce a trustworthy determination — and a defaulted value would
 * produce a confident wrong answer instead of an error. FR-036's principle applies here too: a data
 * problem surfaces as a failure, never as a determination.
 *
 * <p>Carries no member data: the message becomes a log line, and PHI belongs in the audit record.
 */
public class FhirMappingException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public FhirMappingException(String message) {
    super(message);
  }

  public FhirMappingException(String message, Throwable cause) {
    super(message, cause);
  }
}
