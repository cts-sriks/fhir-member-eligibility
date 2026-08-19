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
 * FR-003 and prompt-cache integrity (risk R-6).
 *
 * <p>Two boundaries, each protecting something that would otherwise fail silently:
 *
 * <ul>
 *   <li>The agent reaches data only through the domain port. If it could call the FHIR adapter
 *       directly it would bypass {@code DeterminationEngine}, and the two modes could then disagree —
 *       which FR-003 says is a defect. Having one path is what makes that structural rather than
 *       something tests hope for.
 *   <li>Nothing interpolates dynamic content into a prompt. A timestamp or member identifier in the
 *       system prompt invalidates the prompt cache on every request <em>and</em> places PHI in the
 *       longest-lived part of the request. Neither raises an error; the first shows up only as cost.
 * </ul>
 *
 * <p>Rules for packages that do not exist yet {@link #abort} rather than pass, because a green
 * architecture test that examined nothing is precisely the failure being guarded against.
 */
class AgentBoundaryArchTest {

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
              + "). Skipping rather than passing vacuously.");
    }
  }

  @Test
  @DisplayName("the agent layer never touches the FHIR adapter directly")
  void agentReachesDataOnlyThroughTheDomainPort() {
    requirePackage("agent", "T074-T087");
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.example.eligibility.agent..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("com.example.eligibility.fhir..", "ca.uhn.fhir..", "org.hl7.fhir..")
            .because(
                "bypassing DeterminationEngine would let Agent Mode and Query Mode reach different"
                    + " answers for the same question, which FR-003 defines as a defect")
            .allowEmptyShould(false);
    rule.check(allClasses);
  }

  @Test
  @DisplayName("the agent layer does not reach the audit writer directly")
  void agentDoesNotWriteAuditRecordsItself() {
    requirePackage("agent", "T074-T087");
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("com.example.eligibility.agent..")
            .should()
            .dependOnClassesThat()
            .haveNameMatching(".*AuditWriter.*")
            .because(
                "audit writes are the responsibility of the inquiry service, so that one code path"
                    + " records every inquiry in both modes (FR-030) rather than two paths each"
                    + " recording most of them")
            .allowEmptyShould(false);
    rule.check(allClasses);
  }

  @Test
  @DisplayName("prompt loading has no dependency on anything time-varying or member-specific")
  void promptsAreStatic() {
    requirePackage("agent", "T075/T076");
    ArchRule rule =
        noClasses()
            .that()
            .haveSimpleNameContaining("PromptLibrary")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("com.example.eligibility.domain.model..", "java.time..")
            .because(
                "a prompt that interpolates a timestamp or member detail invalidates the cache on"
                    + " every request and puts PHI in the most-cached part of it — neither of which"
                    + " raises an error (risk R-6)")
            .allowEmptyShould(false);
    rule.check(allClasses);
  }
}
