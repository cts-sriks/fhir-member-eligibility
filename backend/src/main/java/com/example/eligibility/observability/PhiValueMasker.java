package com.example.eligibility.observability;

import com.fasterxml.jackson.core.JsonStreamContext;
import net.logstash.logback.mask.ValueMasker;

/**
 * Redacts PHI from JSON log values, inside the encoder (Gate 3).
 *
 * <p>The JSON counterpart to {@link PhiRedactingConverter}. Regex over a whole serialised line would
 * corrupt the document, so masking happens per value as Jackson writes it.
 *
 * <p>This catches PHI that reaches a structured field — a member identifier interpolated into a
 * message, or one placed in the MDC. Masking by <em>field name</em> (birth dates, member names) is
 * configured separately in {@code logback-spring.xml}, because there the key disambiguates a date of
 * birth from a date of service and a regex cannot.
 */
public class PhiValueMasker implements ValueMasker {

  @Override
  public Object mask(JsonStreamContext context, Object value) {
    if (!(value instanceof CharSequence text)) {
      // Numbers, booleans, and timestamps carry no recognisable PHI signature. Returning null tells
      // the encoder to write the value unchanged.
      return null;
    }
    String redacted = PhiPatterns.redact(text.toString());
    return redacted.equals(text.toString()) ? null : redacted;
  }
}
