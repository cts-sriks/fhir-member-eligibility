package com.example.eligibility.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.eligibility.domain.model.AdministrativeGender;
import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.CoveragePeriod;
import com.example.eligibility.domain.model.CoverageStatus;
import com.example.eligibility.domain.model.DeterminationOutcome;
import com.example.eligibility.domain.model.EligibilityDetermination;
import com.example.eligibility.domain.model.FhirResourceType;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.NetworkAffiliation;
import com.example.eligibility.domain.model.PersonName;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.SubscriberRelationship;
import com.example.eligibility.domain.model.ids.CoverageId;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.domain.model.ids.PayerId;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The FR-004 outcome set, and the rule that no two of its members may be conflated.
 *
 * <p>Runs with plain objects — no container, no server, no model call — which is the payoff of the
 * domain-purity constraint {@code DomainPurityArchTest} enforces.
 */
class DeterminationEngineTest {

  private static final LocalDate SERVICE_DATE = LocalDate.of(2026, 6, 15);
  private static final Instant AS_OF = Instant.parse("2026-08-17T14:02:11Z");

  private final DeterminationEngine engine = new DeterminationEngine();

  private static Member member(String id, String family) {
    return new Member(
        Optional.of(new MemberId(id)),
        new PersonName(family, List.of("Test")),
        LocalDate.of(1979, 4, 12),
        AdministrativeGender.FEMALE,
        Optional.empty());
  }

  private static Coverage coverage(String id, int precedence, CoverageStatus status, LocalDate start, LocalDate end) {
    return new Coverage(
        new CoverageId(id),
        new MemberId("M10023481"),
        new PayerId("EXH"),
        "PPO-GOLD-2026",
        "Gold PPO 2026",
        Optional.empty(),
        status,
        CoveragePeriod.closed(start, end),
        SubscriberRelationship.SELF,
        precedence,
        NetworkAffiliation.IN_NETWORK);
  }

  private static Set<SourceRecordRef> refs() {
    return Set.of(SourceRecordRef.of(FhirResourceType.PATIENT, "Patient/4471", AS_OF));
  }

  @Nested
  @DisplayName("the six outcomes are reachable and distinct")
  class SixOutcomes {

    @Test
    @DisplayName("no candidates -> NO_MEMBER_MATCH, and never 'not covered'")
    void noMemberMatch() {
      EligibilityDetermination d = engine.determine(List.of(), List.of(), SERVICE_DATE, AS_OF, Set.of());

      assertThat(d.outcome()).isEqualTo(DeterminationOutcome.NO_MEMBER_MATCH);
      // The single most damaging confusion in the feature. A member who exists and is covered, but
      // whose name was mistyped, must not be told their coverage is inactive.
      assertThat(d.outcome())
          .isNotIn(DeterminationOutcome.COVERAGE_INACTIVE, DeterminationOutcome.NO_COVERAGE_ON_RECORD);
      assertThat(d.matchedMembers()).isEmpty();
      assertThat(d.coverages()).isEmpty();
    }

    @Test
    @DisplayName("two candidates -> MULTIPLE_MEMBER_MATCH with no coverage disclosed")
    void multipleMemberMatch() {
      EligibilityDetermination d =
          engine.determine(
              List.of(member("M10044001", "Nguyen"), member("M10044002", "Nguyen")),
              List.of(coverage("C1", 1, CoverageStatus.ACTIVE, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))),
              SERVICE_DATE,
              AS_OF,
              refs());

      assertThat(d.outcome()).isEqualTo(DeterminationOutcome.MULTIPLE_MEMBER_MATCH);
      assertThat(d.matchedMembers()).hasSize(2);
      // Coverage was available and is still withheld: disclosing it would attribute one person's
      // policy to whichever of them the representative happens to be talking to (FR-009).
      assertThat(d.coverages()).isEmpty();
    }

    @Test
    @DisplayName("one candidate, no coverages -> NO_COVERAGE_ON_RECORD")
    void noCoverageOnRecord() {
      EligibilityDetermination d =
          engine.determine(List.of(member("M10055001", "Okafor")), List.of(), SERVICE_DATE, AS_OF, refs());

      assertThat(d.outcome()).isEqualTo(DeterminationOutcome.NO_COVERAGE_ON_RECORD);
      assertThat(d.matchedMembers()).hasSize(1);
    }

    @Test
    @DisplayName("one candidate, in-force coverage -> COVERAGE_ACTIVE")
    void coverageActive() {
      EligibilityDetermination d =
          engine.determine(
              List.of(member("M10023481", "Delgado")),
              List.of(coverage("C1", 1, CoverageStatus.ACTIVE, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))),
              SERVICE_DATE,
              AS_OF,
              refs());

      assertThat(d.outcome()).isEqualTo(DeterminationOutcome.COVERAGE_ACTIVE);
      assertThat(d.coverages()).hasSize(1);
    }

    @Test
    @DisplayName("one candidate, expired coverage -> COVERAGE_INACTIVE, with the period still returned")
    void coverageInactive() {
      EligibilityDetermination d =
          engine.determine(
              List.of(member("M10077001", "Ferreira")),
              List.of(coverage("C9", 1, CoverageStatus.CANCELLED, LocalDate.of(2024, 1, 1), LocalDate.of(2025, 6, 30))),
              SERVICE_DATE,
              AS_OF,
              refs());

      assertThat(d.outcome()).isEqualTo(DeterminationOutcome.COVERAGE_INACTIVE);
      // Returned deliberately: without the period the representative can say "no" but not "why", and
      // the follow-up question is always why.
      assertThat(d.coverages()).hasSize(1);
      assertThat(d.decidingCoverage()).isPresent();
    }

    @Test
    @DisplayName("abstention -> INDETERMINATE with a stated reason")
    void indeterminate() {
      EligibilityDetermination d =
          engine.indeterminate(SERVICE_DATE, AS_OF, "the coverage record is missing a plan identifier", Set.of());

      assertThat(d.outcome()).isEqualTo(DeterminationOutcome.INDETERMINATE);
      assertThat(d.unavailableReason()).contains("the coverage record is missing a plan identifier");
    }

    @Test
    @DisplayName("an abstention without a reason is rejected")
    void indeterminateNeedsAReason() {
      assertThatThrownBy(() -> engine.indeterminate(SERVICE_DATE, AS_OF, "  ", Set.of()))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("what is missing");
    }
  }

  @Nested
  @DisplayName("coordination of benefits")
  class CoordinationOfBenefits {

    @Test
    @DisplayName("an active secondary covers a member whose primary has lapsed")
    void activeSecondaryStillCovers() {
      Coverage lapsedPrimary =
          coverage("C-primary", 1, CoverageStatus.CANCELLED, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31));
      Coverage activeSecondary =
          coverage("C-secondary", 2, CoverageStatus.ACTIVE, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

      EligibilityDetermination d =
          engine.determine(
              List.of(member("M10066001", "Schmidt")),
              List.of(lapsedPrimary, activeSecondary),
              SERVICE_DATE,
              AS_OF,
              refs());

      // Deciding on the primary alone would report this member as uncovered while they hold active
      // secondary coverage — a false negative with real financial consequences.
      assertThat(d.outcome()).isEqualTo(DeterminationOutcome.COVERAGE_ACTIVE);
      assertThat(d.coverages()).extracting(c -> c.coverageId().value()).containsExactly("C-secondary");
    }

    @Test
    @DisplayName("coverages are ordered by precedence, primary first")
    void orderedByPrecedence() {
      Coverage secondary =
          coverage("C-secondary", 2, CoverageStatus.ACTIVE, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
      Coverage primary =
          coverage("C-primary", 1, CoverageStatus.ACTIVE, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

      EligibilityDetermination d =
          engine.determine(
              List.of(member("M10066001", "Schmidt")),
              List.of(secondary, primary),
              SERVICE_DATE,
              AS_OF,
              refs());

      assertThat(d.coverages())
          .extracting(c -> c.coverageId().value())
          .containsExactly("C-primary", "C-secondary");
      assertThat(d.decidingCoverage().orElseThrow().isPrimary()).isTrue();
    }
  }

  @Nested
  @DisplayName("citations")
  class Citations {

    @Test
    @DisplayName("an outcome asserting coverage cannot be built without a citation")
    void assertionsRequireCitations() {
      assertThatThrownBy(
              () ->
                  engine.determine(
                      List.of(member("M10023481", "Delgado")),
                      List.of(
                          coverage("C1", 1, CoverageStatus.ACTIVE, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))),
                      SERVICE_DATE,
                      AS_OF,
                      Set.of()))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("must cite its supporting records");
    }

    @Test
    @DisplayName("a no-match needs no citation, because there is nothing to cite")
    void noMatchNeedsNoCitation() {
      // The uniform "references must be non-empty" rule in data-model.md cannot hold here: demanding
      // a citation for an absence would force a fabricated one.
      assertThat(engine.determine(List.of(), List.of(), SERVICE_DATE, AS_OF, Set.of()).references()).isEmpty();
    }
  }
}
