package com.example.eligibility.observability;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Textual signatures of protected health information, and the redaction applied to them.
 *
 * <p>This is a <em>backstop</em>, and it is important to be clear about that. The primary control is
 * that PHI-bearing domain types refuse to stringify themselves ({@code Member.toString()} returns
 * {@code Member[redacted]}) and that an ArchUnit rule forbids passing them to a logger. Regex over a
 * formatted log line is the last line of defence, not the first — a masker alone cannot catch a name
 * it has no way to recognise as a name.
 *
 * <p>Deliberately <strong>not</strong> masked: bare dates. A date of birth and a date of service are
 * textually identical, and masking every {@code yyyy-MM-dd} would strip the single most useful field
 * for debugging an eligibility determination while catching a value that is not identifying on its
 * own. Birth dates are instead masked by JSON field name in {@code logback-spring.xml}, where the key
 * disambiguates them.
 */
public final class PhiPatterns {

  /** What a redacted value is replaced with. Distinctive so its presence is greppable in a log. */
  public static final String REDACTED = "[PHI-REDACTED]";

  /**
   * Payer-assigned member identifiers. Broad on purpose: a letter prefix followed by 6–12 digits
   * covers the local format and the common variants, and over-masking an identifier costs nothing
   * while under-masking one puts PHI in a log aggregator.
   */
  private static final Pattern MEMBER_ID = Pattern.compile("\\b[A-Z]{1,3}\\d{6,12}\\b");

  /** Social security numbers, which should never appear here at all — masked in case they do. */
  private static final Pattern SSN = Pattern.compile("\\b\\d{3}-\\d{2}-\\d{4}\\b");

  /** Anything that looks like a bearer token or API key that reached a log line. */
  private static final Pattern SECRET =
      Pattern.compile("\\b(sk-ant-[A-Za-z0-9_-]{8,}|Bearer\\s+[A-Za-z0-9._-]{16,})");

  private static final List<Pattern> ALL = List.of(SECRET, SSN, MEMBER_ID);

  private PhiPatterns() {}

  /** Replace every recognised PHI or secret signature in {@code text}. Null-safe. */
  public static String redact(String text) {
    if (text == null || text.isEmpty()) {
      return text;
    }
    String result = text;
    for (Pattern pattern : ALL) {
      result = pattern.matcher(result).replaceAll(REDACTED);
    }
    return result;
  }

  /** True when the text would be altered by redaction. Used by tests to assert the rules bite. */
  public static boolean containsPhiSignature(String text) {
    return text != null && !text.equals(redact(text));
  }
}
