package com.example.eligibility.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.eligibility.domain.model.Accumulator;
import com.example.eligibility.domain.model.Benefit;
import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.CoveragePeriod;
import com.example.eligibility.domain.model.CoverageStatus;
import com.example.eligibility.domain.model.CoveredStatus;
import com.example.eligibility.domain.model.DeterminationOutcome;
import com.example.eligibility.domain.model.EligibilityDetermination;
import com.example.eligibility.domain.model.FhirResourceType;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.MonetaryAmount;
import com.example.eligibility.domain.model.NetworkAffiliation;
import com.example.eligibility.domain.model.PersonName;
import com.example.eligibility.domain.model.Service;
import com.example.eligibility.domain.model.ServiceCode;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.SubscriberRelationship;
import com.example.eligibility.domain.model.Trilean;
import com.example.eligibility.domain.model.AdministrativeGender;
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
 * "The plan does not cover this" is not "we do not know" (T107, FR-025).
 *
 * <p>These two answers arrive from FHIR as almost the same thing — an item with {@code excluded = true}
 * versus no item at all — and both look like an absence of benefit data. To a member they could not be
 * more different: the first means "do not book this, you will pay it all", the second means "let me find
 * out". A system that collapses them tells people to skip care that is in fact covered.
 */
class CoveredStatusTest {

  private static final CoverageId COVERAGE = new CoverageId("cov-delgado-active");
  private static final MemberId MEMBER = new MemberId("M10023481");
  private static final LocalDate SERVICE_DATE = LocalDate.of(2026, 8, 18);
  private static final Instant AS_OF = Instant.parse("2026-08-15T02:00:00Z");
  private static final Service MRI =
      new Service(new ServiceCode("http://www.ama-assn.org/go/cpt", "70551"), Optional.of("MRI brain"));

  private static final Set<SourceRecordRef> REFS =
      Set.of(SourceRecordRef.of(FhirResourceType.COVERAGE_ELIGIBILITY_RESPONSE, "CoverageEligibilityResponse/cer", AS_OF));

  private static Benefit benefit(CoveredStatus status) {
    return new Benefit(
        COVERAGE,
        MRI,
        status,
        NetworkAffiliation.IN_NETWORK,
        MonetaryAmount.notRecorded(),
        Optional.empty(),
        Trilean.UNKNOWN,
        AS_OF);
  }

  @Nested
  @DisplayName("the three lookup kinds stay distinct")
  class ThreeKinds {

    @Test
    @DisplayName("NOT_COVERED carries the exclusion, so the representative can state the answer")
    void notCoveredCarriesTerms() {
      BenefitLookupResult result = BenefitLookupResult.notCovered(benefit(CoveredStatus.NOT_COVERED), REFS);

      assertThat(result.kind()).isEqualTo(BenefitLookupResult.Kind.NOT_COVERED);
      assertThat(result.benefit()).isPresent();
      assertThat(result.benefit().orElseThrow().covered()).isEqualTo(CoveredStatus.NOT_COVERED);
      // A definite "no" is still an assertion about the member's plan and must be traceable.
      assertThat(result.references()).isNotEmpty();
    }

    @Test
    @DisplayName("UNAVAILABLE carries nothing at all — there is nothing to cite")
    void unavailableCarriesNothing() {
      BenefitLookupResult result = BenefitLookupResult.unavailable();

      assertThat(result.kind()).isEqualTo(BenefitLookupResult.Kind.UNAVAILABLE);
      assertThat(result.benefit()).isEmpty();
      assertThat(result.accumulators()).isEmpty();
      assertThat(result.references()).isEmpty();
    }

    @Test
    @DisplayName("FOUND cannot be constructed without terms")
    void foundNeedsTerms() {
      assertThatThrownBy(
              () ->
                  new BenefitLookupResult(
                      BenefitLookupResult.Kind.FOUND, Optional.empty(), List.<Accumulator>of(), REFS))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("benefit terms");
    }

    @Test
    @DisplayName("FOUND cannot be constructed without a citation")
    void foundNeedsCitation() {
      assertThatThrownBy(
              () ->
                  BenefitLookupResult.found(
                      benefit(CoveredStatus.COVERED), List.<Accumulator>of(), Set.<SourceRecordRef>of()))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("cite at least one source record");
    }
  }

  @Nested
  @DisplayName("attaching to a determination")
  class Attaching {

    private final DeterminationEngine engine = new DeterminationEngine();

    private EligibilityDetermination activeCoverage() {
      return engine.determine(
          List.of(member()), List.of(coverage()), SERVICE_DATE, AS_OF, coverageRefs());
    }

    @Test
    @DisplayName("an exclusion attaches as a benefit stating NOT_COVERED")
    void exclusionAttaches() {
      EligibilityDetermination result =
          engine.withBenefit(
              activeCoverage(),
              BenefitLookupResult.notCovered(benefit(CoveredStatus.NOT_COVERED), REFS),
              SERVICE_DATE);

      assertThat(result.benefits()).hasSize(1);
      assertThat(result.benefits().get(0).covered()).isEqualTo(CoveredStatus.NOT_COVERED);
      // Coverage is still active. "Your policy is in force but this service is excluded" is the whole
      // point — degrading the coverage answer would answer a question nobody asked.
      assertThat(result.outcome()).isEqualTo(DeterminationOutcome.COVERAGE_ACTIVE);
      assertThat(result.coverages()).isNotEmpty();
    }

    @Test
    @DisplayName("unavailable detail leaves the coverage determination untouched — no empty benefit")
    void unavailableAttachesNothing() {
      EligibilityDetermination base = activeCoverage();
      EligibilityDetermination result =
          engine.withBenefit(base, BenefitLookupResult.unavailable(), SERVICE_DATE);

      // Not an empty benefit with UNDETERMINED, and not a NOT_COVERED: nothing. The absence of a
      // benefit in the response is what the UI reads as "detail unavailable".
      assertThat(result.benefits()).isEmpty();
      assertThat(result).isEqualTo(base);
    }

    @Test
    @DisplayName("benefit detail does not attach to inactive coverage")
    void notAttachedToInactive() {
      Coverage lapsed =
          new Coverage(
              COVERAGE,
              MEMBER,
              new PayerId("payer-example-health"),
              "PPO-GOLD-2026",
              "PPO Gold 2026",
              Optional.empty(),
              CoverageStatus.CANCELLED,
              CoveragePeriod.closed(LocalDate.of(2024, 1, 1), LocalDate.of(2025, 6, 30)),
              SubscriberRelationship.SELF,
              1,
              NetworkAffiliation.IN_NETWORK);

      EligibilityDetermination inactive =
          engine.determine(List.of(member()), List.of(lapsed), SERVICE_DATE, AS_OF, coverageRefs());

      EligibilityDetermination result =
          engine.withBenefit(
              inactive, BenefitLookupResult.found(benefit(CoveredStatus.COVERED), List.of(), REFS), SERVICE_DATE);

      assertThat(inactive.outcome()).isEqualTo(DeterminationOutcome.COVERAGE_INACTIVE);
      // Quoting a $40 copay under a cancelled policy invites the member to book the appointment.
      assertThat(result.benefits()).isEmpty();
    }
  }

  private static Member member() {
    return new Member(
        Optional.of(MEMBER),
        new PersonName("Delgado", List.of("Maria")),
        LocalDate.of(1979, 4, 12),
        AdministrativeGender.FEMALE,
        Optional.empty());
  }

  private static Coverage coverage() {
    return new Coverage(
        COVERAGE,
        MEMBER,
        new PayerId("payer-example-health"),
        "PPO-GOLD-2026",
        "PPO Gold 2026",
        Optional.of("GRP-88213"),
        CoverageStatus.ACTIVE,
        CoveragePeriod.closed(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)),
        SubscriberRelationship.SELF,
        1,
        NetworkAffiliation.IN_NETWORK);
  }

  private static Set<SourceRecordRef> coverageRefs() {
    return Set.of(SourceRecordRef.of(FhirResourceType.PATIENT, "Patient/pat-delgado-maria", AS_OF));
  }
}
