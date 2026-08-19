package com.example.eligibility.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assumptions.abort;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Gate 7 and FR-018: nothing in this codebase can write to the source of record.
 *
 * <p>The guarantee is structural rather than gated. The HAPI client is constructed without write
 * capability, so there is no mutating path to authorize, refuse, or reason about — and no prompt can
 * talk the agent into one, because the method it would need does not exist in the binary.
 *
 * <p>Rules whose subject package does not exist yet {@link #abort} with a clear message instead of
 * passing. An architecture test that reports success because it examined nothing is the failure mode
 * this whole class is meant to prevent.
 */
class ReadOnlyArchTest {

  private static JavaClasses allClasses;

  @BeforeAll
  static void importClasses() {
    allClasses =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.example.eligibility");
  }

  private static void requirePackage(String suffix, String taskRef) {
    boolean present =
        allClasses.stream().anyMatch(c -> c.getPackageName().startsWith("com.example.eligibility." + suffix));
    if (!present) {
      abort(
          "package com.example.eligibility."
              + suffix
              + " does not exist yet ("
              + taskRef
              + "). Skipping rather than passing vacuously — this rule must run once the package lands.");
    }
  }

  @Test
  @DisplayName("no code calls a FHIR write operation")
  void noFhirWriteOperations() {
    requirePackage("fhir", "T053/T119");
    ArchRule rule =
        noClasses()
            .should()
            .callMethodWhere(
                com.tngtech.archunit.core.domain.JavaCall.Predicates.target(
                        com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner(
                            com.tngtech.archunit.base.DescribedPredicate.describe(
                                "a HAPI client type",
                                javaClass -> javaClass.getPackageName().startsWith("ca.uhn.fhir"))))
                    .and(
                        com.tngtech.archunit.core.domain.JavaCall.Predicates.target(
                            com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching(
                                "create|update|delete|patch|transaction"))))
            .because(
                "FR-018 holds because no write path exists, not because one is guarded. A write method"
                    + " appearing here means the guarantee has quietly become a policy")
            .allowEmptyShould(false);
    rule.check(allClasses);
  }

  @Test
  @DisplayName("no agent tool class exposes a mutating operation")
  void agentToolsAreReadOnly() {
    requirePackage("agent.tools", "T077/T078/T122");
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.example.eligibility.agent.tools..")
            .should()
            .haveNameMatching(".*(Create|Update|Delete|Submit|Send|Write|Modify).*")
            .because(
                "all three tools are classified read-only in contracts/agent-tools.md; adding a"
                    + " mutating tool requires a constitution amendment, not a code review")
            .allowEmptyShould(false);
    rule.check(allClasses);
  }
}
