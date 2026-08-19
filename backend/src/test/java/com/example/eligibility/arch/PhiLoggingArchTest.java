package com.example.eligibility.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.PersonName;
import com.example.eligibility.observability.PhiPatterns;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Gate 3 (Principle II, NON-NEGOTIABLE): protected health information does not reach a log sink.
 *
 * <p><strong>An honest limitation, stated up front.</strong> The rule one would most like to write —
 * "no logger call receives a PHI-bearing type as an argument" — is not expressible in ArchUnit, which
 * sees call targets and their declared parameter types but not the argument expressions at each call
 * site. Pretending otherwise with a rule that looks strict and checks nothing would be worse than
 * admitting the gap.
 *
 * <p>The guarantee is therefore layered, and this class tests the layers that are statically
 * checkable:
 *
 * <ol>
 *   <li>PHI-bearing types refuse to stringify themselves — verified here by calling {@code toString}.
 *       This is the strongest control, because it holds no matter how the value reaches a log line.
 *   <li>Nothing writes to the console directly, bypassing the redacting appender — verified here.
 *   <li>The appender redacts identifier-shaped values — verified here against {@link PhiPatterns}.
 *   <li>End to end, PHI appears in the audit record and not in {@code logs/application.json} —
 *       verified by {@code PhiRedactionIT} (T093), which is where the runtime claim is actually made.
 * </ol>
 */
class PhiLoggingArchTest {

  private static JavaClasses allClasses;

  @BeforeAll
  static void importClasses() {
    allClasses =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.example.eligibility");
  }

  @Test
  @DisplayName("PHI-bearing types do not expose their contents through toString")
  void phiTypesRedactThemselves() {
    // The control that survives every route to a log line: string interpolation, a structured
    // argument, an exception message, a debugger dump.
    Member member =
        new Member(
            Optional.empty(),
            new PersonName("Delgado", List.of("Maria")),
            LocalDate.of(1979, 4, 12),
            com.example.eligibility.domain.model.AdministrativeGender.FEMALE,
            Optional.empty());

    assertThat(member.toString()).isEqualTo("Member[redacted]").doesNotContain("Delgado", "1979");
    assertThat(member.name().toString()).isEqualTo("PersonName[redacted]").doesNotContain("Delgado");
  }

  @Test
  @DisplayName("nothing writes to the console directly, bypassing the redacting appender")
  void noDirectConsoleAccess() {
    ArchRule rule =
        noClasses()
            .that()
            .resideOutsideOfPackage("com.example.eligibility.observability..")
            .should()
            .accessField(System.class, "out")
            .orShould()
            .accessField(System.class, "err")
            .because(
                "console output does not pass through the Logback pipeline, so it is never redacted"
                    + " (Gate 3)")
            .allowEmptyShould(false);
    rule.check(allClasses);
  }

  @Test
  @DisplayName("the redaction patterns actually bite on realistic values")
  void redactionPatternsWork() {
    // A masker that silently matches nothing is the same failure as a vacuous ArchUnit rule.
    assertThat(PhiPatterns.redact("lookup for member M10023481 failed"))
        .doesNotContain("M10023481")
        .contains(PhiPatterns.REDACTED);
    assertThat(PhiPatterns.redact("token sk-ant-abc123def456ghi")).doesNotContain("sk-ant-abc123def456ghi");
    assertThat(PhiPatterns.redact("ssn 123-45-6789")).doesNotContain("123-45-6789");
  }

  @Test
  @DisplayName("a service date is NOT redacted — masking it would strip the most useful debug field")
  void serviceDatesSurviveRedaction() {
    // Deliberate: a date of birth and a date of service are textually identical, so dates are masked
    // by JSON field name in logback-spring.xml rather than by regex. Asserting the non-behaviour so a
    // future broadening of the patterns is a conscious decision rather than an accident.
    assertThat(PhiPatterns.redact("evaluating coverage on 2026-06-15")).contains("2026-06-15");
  }
}
