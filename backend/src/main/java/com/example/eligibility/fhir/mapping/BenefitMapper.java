package com.example.eligibility.fhir.mapping;

import com.example.eligibility.domain.BenefitLookupResult;
import com.example.eligibility.domain.model.Accumulator;
import com.example.eligibility.domain.model.AccumulatorScope;
import com.example.eligibility.domain.model.AccumulatorType;
import com.example.eligibility.domain.model.Benefit;
import com.example.eligibility.domain.model.CoveredStatus;
import com.example.eligibility.domain.model.FhirResourceType;
import com.example.eligibility.domain.model.MonetaryAmount;
import com.example.eligibility.domain.model.NetworkAffiliation;
import com.example.eligibility.domain.model.Percentage;
import com.example.eligibility.domain.model.PlanYear;
import com.example.eligibility.domain.model.Service;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.Trilean;
import com.example.eligibility.domain.model.ids.CoverageId;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.hl7.fhir.r4.model.CoverageEligibilityResponse;
import org.hl7.fhir.r4.model.Money;
import org.springframework.stereotype.Component;

/**
 * Maps FHIR {@code CoverageEligibilityResponse} to benefit terms and accumulators (T118).
 *
 * <h2>The rule that governs every line of this class</h2>
 *
 * FHIR expresses "the plan does not cover this" and "we hold no information about this" using the same
 * absence of data, and a mapper written naturally collapses them. This one does not, because they are
 * different answers to a member (FR-025):
 *
 * <ul>
 *   <li>An {@code item} with {@code excluded = true} is a definite <em>no</em>. Mapped to
 *       {@link BenefitLookupResult.Kind#NOT_COVERED}.
 *   <li>No {@code item} matching the service is an <em>absence of information</em>. Mapped to
 *       {@link BenefitLookupResult.Kind#UNAVAILABLE}.
 * </ul>
 *
 * <p>The same discipline applies to money. FHIR omits {@code allowedMoney} when the payer holds no
 * figure, and omits {@code usedMoney} when nothing has been consumed <em>or</em> when the accumulator
 * simply is not tracked — the wire format does not distinguish those. Every absent element therefore
 * becomes {@link MonetaryAmount#notRecorded()}, never {@code BigDecimal.ZERO}. A representative reading
 * "$0 used" concludes the whole deductible is available; reading "not available" asks (FR-024).
 *
 * <p>Nothing here computes. {@code remaining} is derived in {@link Accumulator#remaining()}, which is
 * the single permitted computation in this feature, and it is applied at display time alongside both of
 * its inputs rather than baked into the mapped value.
 */
@Component
public class BenefitMapper {

  /** {@code CoverageEligibilityResponse.insurance.item.benefit.type} codes this feature reads. */
  private static final String COPAY = "copay";
  private static final String COINSURANCE = "coinsurance";
  private static final String DEDUCTIBLE = "deductible";
  private static final String OUT_OF_POCKET = "out-of-pocket";

  /**
   * Extract the benefit line for one service under one coverage.
   *
   * @param response the payer's eligibility response
   * @param coverageId the coverage the caller established as active; lines for other coverages are
   *     ignored, because quoting a secondary plan's copay against the primary misquotes the member
   * @param service the coded service in question
   * @return {@code FOUND}, {@code NOT_COVERED}, or {@code UNAVAILABLE} — never null
   */
  public BenefitLookupResult toDomain(
      CoverageEligibilityResponse response, CoverageId coverageId, Service service) {

    if (response == null) {
      return BenefitLookupResult.unavailable();
    }

    Instant asOf = created(response);
    Set<SourceRecordRef> references = references(response, asOf);

    Optional<CoverageEligibilityResponse.InsuranceComponent> insurance =
        response.getInsurance().stream()
            .filter(i -> coverageId.value().equals(i.getCoverage().getReferenceElement().getIdPart()))
            .findFirst();

    if (insurance.isEmpty()) {
      // The response says nothing about this coverage. Silence, not a refusal.
      return BenefitLookupResult.unavailable();
    }

    Optional<CoverageEligibilityResponse.ItemsComponent> item =
        insurance.get().getItem().stream().filter(i -> matchesService(i, service)).findFirst();

    if (item.isEmpty()) {
      return BenefitLookupResult.unavailable();
    }

    CoverageEligibilityResponse.ItemsComponent line = item.get();
    NetworkAffiliation network = network(line);

    if (line.hasExcluded() && line.getExcluded()) {
      // A definite exclusion. It carries network and prior-auth context so the representative can
      // explain the answer rather than merely relay it.
      Benefit exclusion =
          new Benefit(
              coverageId,
              service,
              CoveredStatus.NOT_COVERED,
              network,
              MonetaryAmount.notRecorded(),
              Optional.empty(),
              Trilean.UNKNOWN,
              asOf);
      return BenefitLookupResult.notCovered(exclusion, references);
    }

    Benefit benefit =
        new Benefit(
            coverageId,
            service,
            // COVERED only because a benefit line exists and is not excluded. An item that is present
            // but silent on terms is still a statement that the service is in the plan.
            CoveredStatus.COVERED,
            network,
            money(line, COPAY, true),
            coinsurance(line),
            priorAuthorization(line),
            asOf);

    return BenefitLookupResult.found(benefit, accumulators(insurance.get(), line, asOf), references);
  }

  /**
   * Whether a benefit line concerns the requested service.
   *
   * <p>System and code must both match. Matching on the bare code would let a CPT code be answered
   * with an unrelated HCPCS line that happens to share its digits.
   */
  private static boolean matchesService(
      CoverageEligibilityResponse.ItemsComponent item, Service service) {
    if (!item.hasProductOrService()) {
      return false;
    }
    return item.getProductOrService().getCoding().stream()
        .anyMatch(
            c ->
                service.code().code().equals(c.getCode())
                    && service.code().system().equals(c.getSystem() == null ? "" : c.getSystem()));
  }

  /**
   * Accumulators for the deductible and out-of-pocket maximum, scoped to the benefit period.
   *
   * <p>The plan year comes from {@code insurance.benefitPeriod}. Without it the balances cannot be
   * placed in a year, and showing a balance whose year is unknown risks quoting last year's remaining
   * deductible against this year's service — so the accumulator is dropped rather than guessed at
   * (FR-027).
   */
  private static List<Accumulator> accumulators(
      CoverageEligibilityResponse.InsuranceComponent insurance,
      CoverageEligibilityResponse.ItemsComponent item,
      Instant asOf) {

    Optional<PlanYear> planYear = planYear(insurance);
    if (planYear.isEmpty()) {
      return List.of();
    }

    AccumulatorScope scope = scope(item);
    List<Accumulator> result = new ArrayList<>();

    addAccumulator(result, item, DEDUCTIBLE, AccumulatorType.DEDUCTIBLE, scope, planYear.get(), asOf);
    addAccumulator(result, item, OUT_OF_POCKET, AccumulatorType.OUT_OF_POCKET_MAX, scope, planYear.get(), asOf);

    return List.copyOf(result);
  }

  private static void addAccumulator(
      List<Accumulator> target,
      CoverageEligibilityResponse.ItemsComponent item,
      String code,
      AccumulatorType type,
      AccumulatorScope scope,
      PlanYear planYear,
      Instant asOf) {

    Optional<CoverageEligibilityResponse.BenefitComponent> line = benefitLine(item, code);
    if (line.isEmpty()) {
      return;
    }
    // Both amounts are read independently. A line carrying allowedMoney with no usedMoney is a real
    // and common shape, and it must survive as "limit known, consumption unknown" rather than becoming
    // "nothing consumed" — which is what makes Accumulator.remaining() correctly report unavailable.
    target.add(
        new Accumulator(
            type,
            scope,
            planYear,
            toMonetary(line.get().hasAllowed() ? line.get().getAllowed() : null),
            toMonetary(line.get().hasUsed() ? line.get().getUsed() : null),
            asOf));
  }

  private static Optional<CoverageEligibilityResponse.BenefitComponent> benefitLine(
      CoverageEligibilityResponse.ItemsComponent item, String code) {
    return item.getBenefit().stream()
        .filter(b -> b.hasType() && code.equals(b.getType().getCodingFirstRep().getCode()))
        .findFirst();
  }

  /**
   * A monetary benefit value.
   *
   * @param moneyOnly when true, a non-money value (a count, a percentage) is treated as absent rather
   *     than coerced — a copay expressed as an unsigned integer is not dollars, and rendering it as
   *     dollars would quote a figure the payer never recorded
   */
  private static MonetaryAmount money(
      CoverageEligibilityResponse.ItemsComponent item, String code, boolean moneyOnly) {
    Optional<CoverageEligibilityResponse.BenefitComponent> line = benefitLine(item, code);
    if (line.isEmpty() || !line.get().hasAllowed()) {
      return MonetaryAmount.notRecorded();
    }
    org.hl7.fhir.r4.model.Type allowed = line.get().getAllowed();
    if (moneyOnly && !(allowed instanceof Money)) {
      return MonetaryAmount.notRecorded();
    }
    return toMonetary(allowed);
  }

  /** Convert a FHIR {@code allowed[x]} / {@code used[x]} choice element to a domain amount. */
  private static MonetaryAmount toMonetary(org.hl7.fhir.r4.model.Type value) {
    if (!(value instanceof Money m) || m.getValue() == null) {
      // Includes the unsignedInt and string forms. Neither is a money value, and neither is zero.
      return MonetaryAmount.notRecorded();
    }
    String currencyCode = m.getCurrency();
    if (currencyCode == null || currencyCode.isBlank()) {
      // A bare number is not a money value — MonetaryAmount's invariant refuses to hold one, and
      // assuming USD would be a fabricated fact about someone's bill.
      return MonetaryAmount.notRecorded();
    }
    try {
      return MonetaryAmount.recorded(m.getValue(), Currency.getInstance(currencyCode));
    } catch (IllegalArgumentException e) {
      throw new FhirMappingException("benefit amount has an unrecognised currency: " + currencyCode, e);
    }
  }

  /**
   * The coinsurance rate, when the payer states one as a percentage.
   *
   * <p>FHIR allows this slot to hold money instead. A dollar figure is not a rate, so it is reported as
   * absent here rather than reinterpreted — the copay slot is where dollars belong.
   */
  private static Optional<Percentage> coinsurance(CoverageEligibilityResponse.ItemsComponent item) {
    Optional<CoverageEligibilityResponse.BenefitComponent> line = benefitLine(item, COINSURANCE);
    if (line.isEmpty() || !line.get().hasAllowed()) {
      return Optional.empty();
    }
    org.hl7.fhir.r4.model.Type allowed = line.get().getAllowed();
    if (allowed instanceof org.hl7.fhir.r4.model.UnsignedIntType i && i.getValue() != null) {
      BigDecimal rate = BigDecimal.valueOf(i.getValue().longValue());
      if (rate.compareTo(BigDecimal.ZERO) < 0 || rate.compareTo(new BigDecimal("100")) > 0) {
        throw new FhirMappingException("coinsurance rate outside 0-100: " + rate);
      }
      return Optional.of(new Percentage(rate));
    }
    return Optional.empty();
  }

  /**
   * Whether prior authorization is required.
   *
   * <p>Three states, not two. An absent element means the payer did not say, and answering "no" on its
   * behalf would tell a member to proceed without an authorization they may well need.
   */
  private static Trilean priorAuthorization(CoverageEligibilityResponse.ItemsComponent item) {
    if (!item.hasAuthorizationRequired()) {
      return Trilean.UNKNOWN;
    }
    return item.getAuthorizationRequired() ? Trilean.YES : Trilean.NO;
  }

  private static NetworkAffiliation network(CoverageEligibilityResponse.ItemsComponent item) {
    if (!item.hasNetwork()) {
      return NetworkAffiliation.UNKNOWN;
    }
    String code = item.getNetwork().getCodingFirstRep().getCode();
    if (code == null || code.isBlank()) {
      return NetworkAffiliation.UNKNOWN;
    }
    String normalised = code.trim().toLowerCase(Locale.ROOT);
    if (normalised.startsWith("in")) {
      return NetworkAffiliation.IN_NETWORK;
    }
    if (normalised.startsWith("out")) {
      return NetworkAffiliation.OUT_OF_NETWORK;
    }
    // Unrecognised stays UNKNOWN. Presenting out-of-network terms as in-network understates the
    // member's cost by a wide margin (FR-022).
    return NetworkAffiliation.UNKNOWN;
  }

  private static AccumulatorScope scope(CoverageEligibilityResponse.ItemsComponent item) {
    if (!item.hasUnit()) {
      // Individual is the FHIR default reading and the common case. Family scope must be stated,
      // because an individual balance presented as a family one overstates what is left.
      return AccumulatorScope.INDIVIDUAL;
    }
    String code = item.getUnit().getCodingFirstRep().getCode();
    return "family".equalsIgnoreCase(code) ? AccumulatorScope.FAMILY : AccumulatorScope.INDIVIDUAL;
  }

  private static Optional<PlanYear> planYear(CoverageEligibilityResponse.InsuranceComponent insurance) {
    if (!insurance.hasBenefitPeriod()) {
      return Optional.empty();
    }
    org.hl7.fhir.r4.model.Period period = insurance.getBenefitPeriod();
    String start = period.getStartElement() == null ? null : period.getStartElement().getValueAsString();
    String end = period.getEndElement() == null ? null : period.getEndElement().getValueAsString();
    if (start == null || start.isBlank() || end == null || end.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(new PlanYear(LocalDate.parse(start), LocalDate.parse(end)));
    } catch (java.time.format.DateTimeParseException e) {
      throw new FhirMappingException("benefit period is not a pair of full calendar dates", e);
    }
  }

  /**
   * When the payer computed this response (FR-023).
   *
   * <p>Reported separately from the coverage as-of time because balances lag: a deductible read at
   * 02:00 does not include this morning's claims, and a representative quoting it needs to know that.
   */
  private static Instant created(CoverageEligibilityResponse response) {
    String iso = response.getCreatedElement() == null ? null : response.getCreatedElement().getValueAsString();
    if (iso == null || iso.isBlank()) {
      throw new FhirMappingException(
          "CoverageEligibilityResponse has no created timestamp, so balances cannot be dated (FR-023)");
    }
    try {
      // Parsed via the offset form rather than java.util.Date: the Date accessor reinterprets the
      // instant in the JVM default zone, which would silently move an as-of time across midnight.
      return OffsetDateTime.parse(iso).toInstant();
    } catch (java.time.format.DateTimeParseException e) {
      throw new FhirMappingException("CoverageEligibilityResponse.created is not a full timestamp: " + iso, e);
    }
  }

  /** The records behind the quote, so every figure can be traced back (SC-007, FR-031). */
  private static Set<SourceRecordRef> references(CoverageEligibilityResponse response, Instant asOf) {
    Set<SourceRecordRef> refs = new LinkedHashSet<>();
    refs.add(
        new SourceRecordRef(
            FhirResourceType.COVERAGE_ELIGIBILITY_RESPONSE,
            response.getIdElement().toUnqualifiedVersionless().getValue(),
            Optional.ofNullable(response.getIdElement().getVersionIdPart()),
            asOf));
    return refs;
  }
}
