package com.example.eligibility.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Gate 1 and Gate 4: the domain layer depends on nothing.
 *
 * <p>This is what lets {@code DeterminationEngine} be unit-tested against plain objects with no
 * container, no server, and no model call — the FR-004 truth table is the most consequential logic in
 * the feature and must be testable in milliseconds. It is also what keeps FHIR's pervasive optionality
 * from leaking into determination logic as defensive null checks.
 *
 * <p>Every rule below uses {@code allowEmptyShould(false)}. Without it, a rule whose subject set is
 * empty passes silently, and an architecture test that passes because it examined nothing is worse
 * than no test — it reports a guarantee that was never checked.
 */
class DomainPurityArchTest {

  private static JavaClasses domainClasses;

  @BeforeAll
  static void importClasses() {
    domainClasses =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.example.eligibility.domain");
  }

  @Test
  @DisplayName("the domain package is actually populated (guards against vacuous rules below)")
  void domainIsNotEmpty() {
    // If this ever fails, every rule in this class was passing for the wrong reason.
    assertThat(domainClasses).hasSizeGreaterThan(20);
  }

  @Test
  @DisplayName("domain does not depend on Spring")
  void domainDoesNotDependOnSpring() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.example.eligibility.domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("org.springframework..")
            .because(
                "a domain type that needs an application context cannot be unit-tested cheaply, and the"
                    + " FR-004 truth table must be")
            .allowEmptyShould(false);
    rule.check(domainClasses);
  }

  @Test
  @DisplayName("domain does not depend on HAPI FHIR")
  void domainDoesNotDependOnFhir() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.example.eligibility.domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("ca.uhn.fhir..", "org.hl7.fhir..")
            .because(
                "FHIR vocabulary must stop at the anti-corruption layer; the mapping from an optional"
                    + " wire format to a non-null domain is the adapter's job, not the engine's")
            .allowEmptyShould(false);
    rule.check(domainClasses);
  }

  @Test
  @DisplayName("domain does not depend on the Anthropic SDK")
  void domainDoesNotDependOnAnthropic() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.example.eligibility.domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("com.anthropic..")
            .because(
                "both modes call the same determination path (FR-003); a domain that knew about the"
                    + " model could not serve Query Mode")
            .allowEmptyShould(false);
    rule.check(domainClasses);
  }

  @Test
  @DisplayName("domain does not depend on Jackson or any persistence API")
  void domainDoesNotDependOnSerialisationOrPersistence() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.example.eligibility.domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("com.fasterxml.jackson..", "jakarta.persistence..", "java.sql..", "javax.sql..")
            .because(
                "serialisation and storage concerns belong to the layers that own them; a domain type"
                    + " shaped by its wire format stops being a domain type")
            .allowEmptyShould(false);
    rule.check(domainClasses);
  }
}
