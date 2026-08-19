package com.example.eligibility.observability;

import ch.qos.logback.classic.pattern.ClassicConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

/**
 * Redacts PHI from the formatted message, inside the Logback pipeline (Gate 3).
 *
 * <p>Placement is the point. Constitution Principle II requires redaction "at the logging boundary,
 * never in post-processing", and this converter runs after the message is formatted but before it is
 * written — so a developer cannot defeat it by logging a domain object, interpolating a field, or
 * calling {@code String.format} first. Every one of those paths ends here.
 *
 * <p>Used by the plain-text console appender. The JSON appender masks through
 * {@link PhiValueMasker} and by field name, since redacting a serialised JSON document with a regex
 * over the whole line would corrupt its structure.
 *
 * <p>Registered as {@code phimsg} in {@code logback-spring.xml}. The pattern must use
 * {@code %phimsg} rather than {@code %msg} — an ArchUnit-adjacent check in
 * {@code PhiRedactionIT} asserts the configuration actually does.
 */
public class PhiRedactingConverter extends ClassicConverter {

  @Override
  public String convert(ILoggingEvent event) {
    return PhiPatterns.redact(event.getFormattedMessage());
  }
}
