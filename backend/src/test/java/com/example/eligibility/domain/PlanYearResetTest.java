package com.example.eligibility.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.eligibility.domain.model.Accumulator;
import com.example.eligibility.domain.model.AccumulatorScope;
import com.example.eligibility.domain.model.AccumulatorType;
import com.example.eligibility.domain.model.AdministrativeGender;
import com.example.eligibility.domain.model.Benefit;
import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.CoveragePeriod;
import com.example.eligibility.domain.model.CoverageStatus;
import com.example.eligibility.domain.model.CoveredStatus;
import com.example.eligibility.domain.model.EligibilityDetermination;
import com.example.eligibility.domain.model.FhirResourceType;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.MonetaryAmount;
import com.example.eligibility.domain.model.NetworkAffiliation;
import com.example.eligibility.domain.model.PersonName;
import com.example.eligibility.domain.model.PlanYear;
import com.example.eligibility.domain.model.Service;
import com.example.eligibility.domain.model.ServiceCode;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.SubscriberRelationship;
import com.example.eligibility.domain.model.Trilean;
import com.example.eligibility.domain.model.ids.CoverageId;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.domain.model.ids.PayerId;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Balances do not cross the plan-year boundary (T108, FR-027).
 *
 * <p>The failure mode is quiet and expensive. A member calls in December asking about a January
 * procedure; their deductible is nearly met <em>this</em> year, and quoting that remaining balance
 * against a January date tells them they owe almost nothing when in fact the counter resets and they owe
 * the full amount. Nothing errors, nothing looks wrong, and the member finds out from the bill.
 */
class PlanYearResetTest {

  private static final Currency USD = Currency.getInstance("USD");
  private static final PlanYear YEAR_2026 = new PlanYear(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
  private static final PlanYear YEAR_2027 = new PlanYear(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31));
  private static final Instant AS_OF = Instant.parse("2026-12-20T02:00:00Z");
  private static final CoverageId COVERAGE = new CoverageId("cov-tanaka-openended");
  private static final MemberId MEMBER = new MemberId("M10111001");

  private static Accumulator deductible(PlanYear year, String allowed, String used) {
    return new Accumulator(
        AccumulatorType.DEDUCTIBLE,
        AccumulatorScope.INDIVIDUAL,
        year,
        MonetaryAmount.recorded(new BigDecimal(allowed), USD),
        MonetaryAmount.recorded(new BigDecimal(used), USD),
        AS_OF);
  }

  @Nested
  @DisplayName("appliesTo")
  class AppliesTo {

    @Test
    @DisplayName("both boundary dates fall inside the plan year")
    void boundsInclusive() {
      Accumulator a = deductible(YEAR_2026, "1500.00", "1400.00");

      assertThat(a.appliesTo(LocalDate.of(2026, 1, 1))).isTrue();
      assertThat(a.appliesTo(LocalDate.of(2026, 12, 31))).isTrue();
    }

    @Test
    @DisplayName("the day after the plan year ends is outside it")
    void dayAfterIsOutside() {
      // 2026-12-31 to 2027-01-01 is where the reset happens, and an off-by-one here is exactly the
      // December-call scenario above.
      assertThat(deductible(YEAR_2026, "1500.00", "1400.00").appliesTo(LocalDate.of(2027, 1, 1))).isFalse();
    }

    @Test
    @DisplayName("the day before the plan year starts is outside it")
    void dayBeforeIsOutside() {
      assertThat(deductible(YEAR_2026, "1500.00", "1400.00").appliesTo(LocalDate.of(2025, 12, 31))).isFalse();
    }
  }

  @Nested
  @DisplayName("filtering on attachment")
  class Filtering {

    private final DeterminationEngine engine = new DeterminationEngine();

    @Test
    @DisplayName("an accumulator from a different plan year is dropped, not carried forward")
    void otherYearDropped() {
      LocalDate januaryService = LocalDate.of(2027, 1, 15);

      EligibilityDetermination result =
          engine.withBenefit(
              activeCoverageOn(januaryService),
              BenefitLookupResult.found(
                  benefit(),
                  List.of(
                      // Nearly met — the tempting number.
                      deductible(YEAR_2026, "1500.00", "1400.00"),
                      // The one that actually governs a January service date.
                      deductible(YEAR_2027, "1600.00", "0.00")),
                  refs()),
              januaryService);

      assertThat(result.accumulators()).hasSize(1);
      Accumulator kept = result.accumulators().get(0);
      assertThat(kept.planYear()).isEqualTo(YEAR_2027);
      assertThat(kept.allowed().amount()).contains(new BigDecimal("1600.00"));
      assertThat(kept.remaining().amount()).contains(new BigDecimal("1600.00"));
    }

    @Test
    @DisplayName("no accumulator governs the service date, so none is shown")
    void noneApplicable() {
      LocalDate serviceDate = LocalDate.of(2026, 8, 18);

      EligibilityDetermination result =
          engine.withBenefit(
              activeCoverageOn(serviceDate),
              BenefitLookupResult.found(benefit(), List.of(deductible(YEAR_2027, "1600.00", "300.00")), refs()),
              serviceDate);

      // Showing nothing is right. The alternative — showing next year's balance because it is the only
      // one we hold — presents a figure that does not apply to the date asked about.
      assertThat(result.accumulators()).isEmpty();
      // The benefit terms still attach: copay and network do not reset with the counter.
      assertThat(result.benefits()).hasSize(1);
    }
  }

  @Test
  @DisplayName("a plan year cannot end before it starts")
  void invalidPlanYear() {
    assertThatThrownBy(() -> new PlanYear(LocalDate.of(2026, 12, 31), LocalDate.of(2026, 1, 1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static EligibilityDetermination activeCoverageOn(LocalDate date) {
    Coverage openEnded =
        new Coverage(
            COVERAGE,
            MEMBER,
            new PayerId("payer-example-health"),
            "PPO-GOLD-2026",
            "PPO Gold 2026",
            Optional.empty(),
            CoverageStatus.ACTIVE,
            // Open-ended, so the same policy spans both plan years — which is what makes the
            // accumulator year, not the coverage period, the thing that decides.
            CoveragePeriod.openEnded(LocalDate.of(2019, 4, 1)),
            SubscriberRelationship.SELF,
            1,
            NetworkAffiliation.IN_NETWORK);

    Member member =
        new Member(
            Optional.of(MEMBER),
            new PersonName("Tanaka", List.of("Hiro")),
            LocalDate.of(1958, 1, 21),
            AdministrativeGender.MALE,
            Optional.empty());

    return new DeterminationEngine().determine(List.of(member), List.of(openEnded), date, AS_OF, refs());
  }

  private static Benefit benefit() {
    return new Benefit(
        COVERAGE,
        new Service(new ServiceCode("http://www.ama-assn.org/go/cpt", "70551"), Optional.empty()),
        CoveredStatus.COVERED,
        NetworkAffiliation.IN_NETWORK,
        MonetaryAmount.recorded(new BigDecimal("40.00"), USD),
        Optional.empty(),
        Trilean.UNKNOWN,
        AS_OF);
  }

  private static Set<SourceRecordRef> refs() {
    return Set.of(SourceRecordRef.of(FhirResourceType.PATIENT, "Patient/pat-tanaka-hiro", AS_OF));
  }
}
