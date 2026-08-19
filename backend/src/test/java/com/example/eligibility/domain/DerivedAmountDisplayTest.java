package com.example.eligibility.domain;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.eligibility.api.dto.DeterminationResponse;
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
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A derived amount never travels alone (T105, FR-024).
 *
 * <p>The rule this file defends is easy to state and easy to lose: {@code remaining} may be shown only
 * <em>alongside</em> the {@code allowed} and {@code used} figures it was computed from. Shown by itself,
 * a derived number is indistinguishable from one the payer stated — and a representative who reads
 * "$1,080 remaining" as a payer-recorded fact will defend it as one.
 *
 * <p>Enforced in three places, because a single unit test would only prove the invariant on the day it
 * was written:
 *
 * <ol>
 *   <li>{@link Accumulator} always carries both inputs, so a derivation cannot exist without them.
 *   <li>The wire shape sends all three together — there is no way to serialise the remainder alone.
 *   <li>An architecture rule confines {@code MonetaryAmount.derived} to the one class permitted to
 *       compute, so a future caller cannot mint a derived figure with no inputs behind it.
 * </ol>
 */
class DerivedAmountDisplayTest {

  private static final Currency USD = Currency.getInstance("USD");
  private static final PlanYear YEAR_2026 = new PlanYear(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
  private static final Instant AS_OF = Instant.parse("2026-08-15T02:00:00Z");

  private static Accumulator withBoth() {
    return new Accumulator(
        AccumulatorType.DEDUCTIBLE,
        AccumulatorScope.INDIVIDUAL,
        YEAR_2026,
        MonetaryAmount.recorded(new BigDecimal("1500.00"), USD),
        MonetaryAmount.recorded(new BigDecimal("420.00"), USD),
        AS_OF);
  }

  @Test
  @DisplayName("a derived remainder implies both of its inputs are available")
  void derivationImpliesInputs() {
    Accumulator accumulator = withBoth();

    assertThat(accumulator.remaining().isDerived()).isTrue();
    // The implication holds in the only direction that matters: derived => both inputs present. It is
    // guaranteed by remaining() itself, which returns notRecorded when either input is missing.
    assertThat(accumulator.allowed().isAvailable()).isTrue();
    assertThat(accumulator.used().isAvailable()).isTrue();
  }

  @Test
  @DisplayName("the wire shape carries allowed, used, and remaining together")
  void wireShapeCarriesAllThree() {
    DeterminationResponse.AccumulatorDto dto = onTheWire(withBoth());

    assertThat(dto.remaining().available()).isTrue();
    assertThat(dto.remaining().provenance()).isEqualTo("DERIVED");
    assertThat(dto.allowed().available()).isTrue();
    assertThat(dto.used().available()).isTrue();
    // as-of rides along per accumulator: a balance is only interpretable with its staleness (FR-023).
    assertThat(dto.asOf()).isEqualTo(AS_OF);
  }

  @Test
  @DisplayName("an unavailable remainder is sent as unavailable, not as an absent field")
  void unavailableRemainderIsExplicit() {
    Accumulator noUsed =
        new Accumulator(
            AccumulatorType.DEDUCTIBLE,
            AccumulatorScope.INDIVIDUAL,
            YEAR_2026,
            MonetaryAmount.recorded(new BigDecimal("2000.00"), USD),
            MonetaryAmount.notRecorded(),
            AS_OF);

    DeterminationResponse.AccumulatorDto dto = onTheWire(noUsed);

    // available:false is a positive statement the client must render as "not available". A null field
    // would let a client treat it as zero or blank, which is the failure FR-024 names.
    assertThat(dto.remaining().available()).isFalse();
    assertThat(dto.remaining().amount()).isNull();
    assertThat(dto.allowed().available()).isTrue();
    assertThat(dto.used().available()).isFalse();
  }

  /**
   * Put an accumulator on the wire the way production does.
   *
   * <p>Deliberately routed through {@link DeterminationResponse#from} and {@link
   * DeterminationEngine#withBenefit} rather than the DTO's own factory. The claim under test is that a
   * derived remainder cannot <em>reach a client</em> without its inputs, and only the real assembly path
   * can establish that — calling the mapper directly would prove the mapper works while leaving the
   * route it sits on unexercised.
   */
  private static DeterminationResponse.AccumulatorDto onTheWire(Accumulator accumulator) {
    MemberId memberId = new MemberId("M10023481");
    CoverageId coverageId = new CoverageId("cov-delgado-active");

    Member member =
        new Member(
            Optional.of(memberId),
            new PersonName("Delgado", List.of("Maria")),
            LocalDate.of(1979, 4, 12),
            AdministrativeGender.FEMALE,
            Optional.empty());

    Coverage coverage =
        new Coverage(
            coverageId,
            memberId,
            new PayerId("payer-example-health"),
            "PPO-GOLD-2026",
            "PPO Gold 2026",
            Optional.empty(),
            CoverageStatus.ACTIVE,
            CoveragePeriod.closed(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)),
            SubscriberRelationship.SELF,
            1,
            NetworkAffiliation.IN_NETWORK);

    LocalDate serviceDate = LocalDate.of(2026, 8, 18);
    Set<SourceRecordRef> refs =
        Set.of(SourceRecordRef.of(FhirResourceType.PATIENT, "Patient/pat-delgado-maria", AS_OF));

    Benefit benefit =
        new Benefit(
            coverageId,
            new Service(new ServiceCode("http://www.ama-assn.org/go/cpt", "70551"), Optional.empty()),
            CoveredStatus.COVERED,
            NetworkAffiliation.IN_NETWORK,
            MonetaryAmount.recorded(new BigDecimal("40.00"), USD),
            Optional.empty(),
            Trilean.YES,
            AS_OF);

    DeterminationEngine engine = new DeterminationEngine();
    EligibilityDetermination determination =
        engine.withBenefit(
            engine.determine(List.of(member), List.of(coverage), serviceDate, AS_OF, refs),
            BenefitLookupResult.found(benefit, List.of(accumulator), refs),
            serviceDate);

    DeterminationResponse response =
        DeterminationResponse.from(java.util.UUID.randomUUID(), "QUERY", determination);

    assertThat(response.accumulators()).hasSize(1);
    return response.accumulators().get(0);
  }

  @Test
  @DisplayName("only Accumulator may produce a derived amount")
  void derivationIsConfinedToAccumulator() {
    JavaClasses classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.example.eligibility");

    noClasses()
        .that()
        .doNotHaveFullyQualifiedName("com.example.eligibility.domain.model.Accumulator")
        .and()
        .doNotHaveFullyQualifiedName("com.example.eligibility.domain.model.MonetaryAmount")
        .should()
        .callMethod(MonetaryAmount.class, "derived", BigDecimal.class, Currency.class)
        .because(
            "the accumulator remainder is the only computation this feature permits (FR-024, FR-028);"
                + " a derived amount minted anywhere else would be a figure with no stated inputs")
        .check(classes);
  }
}
