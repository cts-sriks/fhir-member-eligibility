package com.example.eligibility.api.dto;

import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.EligibilityDetermination;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.MonetaryAmount;
import com.example.eligibility.domain.model.SourceRecordRef;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Query Mode response body, matching {@code contracts/rest-api.yaml} (T056).
 *
 * <p>The wire shape enforces two rules that a naive DTO would quietly break:
 *
 * <ul>
 *   <li>{@link MonetaryAmountDto} carries an explicit {@code available} flag. Serialising an
 *       unavailable amount as {@code null} would let a client render it as {@code 0} or an empty cell,
 *       which is the FR-024 failure — a representative reading {@code $0.00} tells the member the
 *       service is free.
 *   <li>{@code references} is always present. A determination that asserts coverage without citing
 *       records cannot be constructed in the domain, and the wire shape does not offer a way to drop
 *       them on the way out (SC-007).
 * </ul>
 */
public record DeterminationResponse(
    UUID inquiryId,
    String mode,
    String outcome,
    LocalDate evaluatedDate,
    Instant coverageAsOf,
    List<MemberSummaryDto> matchedMembers,
    List<CoverageDto> coverages,
    List<BenefitDto> benefits,
    List<AccumulatorDto> accumulators,
    String narrative,
    String unavailableReason,
    List<SourceRecordRefDto> references,
    String informationalDisclaimer) {

  /** Required on every response (FR-006). */
  public static final String DISCLAIMER =
      "This determination is informational and is not a guarantee of payment.";

  public static DeterminationResponse from(UUID inquiryId, String mode, EligibilityDetermination d) {
    return new DeterminationResponse(
        inquiryId,
        mode,
        d.outcome().name(),
        d.evaluatedDate(),
        d.coverageAsOf(),
        d.matchedMembers().stream().map(MemberSummaryDto::from).toList(),
        d.coverages().stream().map(CoverageDto::from).toList(),
        d.benefits().stream().map(BenefitDto::from).toList(),
        d.accumulators().stream().map(AccumulatorDto::from).toList(),
        d.narrative().orElse(null),
        d.unavailableReason().orElse(null),
        d.references().stream().map(SourceRecordRefDto::from).toList(),
        DISCLAIMER);
  }

  /** Minimum-necessary fields to let a representative disambiguate candidates — nothing more. */
  public record MemberSummaryDto(
      String memberId, String familyName, String givenName, LocalDate birthDate, String gender) {

    static MemberSummaryDto from(Member m) {
      return new MemberSummaryDto(
          m.memberId().map(id -> id.value()).orElse(null),
          m.name().family(),
          m.name().given().isEmpty() ? null : m.name().given().get(0),
          m.birthDate(),
          m.gender().name());
    }
  }

  public record CoverageDto(
      String coverageId,
      String status,
      LocalDate periodStart,
      LocalDate periodEnd,
      String planId,
      String planName,
      String groupNumber,
      String subscriberRelationship,
      int precedence,
      String network) {

    static CoverageDto from(Coverage c) {
      return new CoverageDto(
          c.coverageId().value(),
          c.status().name(),
          c.period().start(),
          // null means open-ended, which the OpenAPI schema documents. Clients must not render an
          // absent end date as "expired".
          c.period().end().orElse(null),
          c.planId(),
          c.planName(),
          c.groupNumber().orElse(null),
          c.subscriberRelationship().name(),
          c.precedence(),
          c.network().name());
    }
  }

  /**
   * Benefit terms for one service under one coverage.
   *
   * <p>{@code covered} carries {@code COVERED} / {@code NOT_COVERED} / {@code UNDETERMINED} rather than
   * a boolean. A benefit line that is absent from this list altogether means the detail is
   * <em>unavailable</em>, which is a third answer again — and the one most easily mistaken for a "no"
   * (FR-025).
   *
   * <p>{@code priorAuthorizationRequired} is likewise three-valued. {@code UNKNOWN} means the payer did
   * not say; a client rendering it as "not required" would send a member to a procedure they cannot get
   * approved.
   */
  public record BenefitDto(
      String coverageId,
      String serviceSystem,
      String serviceCode,
      String serviceDisplay,
      String covered,
      String network,
      MonetaryAmountDto copay,
      String coinsuranceRatePercent,
      String priorAuthorizationRequired,
      Instant asOf) {

    static BenefitDto from(com.example.eligibility.domain.model.Benefit b) {
      return new BenefitDto(
          b.coverageId().value(),
          b.service().code().system(),
          b.service().code().code(),
          b.service().display().orElse(null),
          b.covered().name(),
          b.network().name(),
          MonetaryAmountDto.from(b.copay()),
          // A decimal string for the same reason money is: a float round-trip on a rate the member is
          // quoted is a silent corruption.
          b.coinsuranceRate().map(p -> p.value().toPlainString()).orElse(null),
          b.priorAuthorizationRequired().name(),
          b.asOf());
    }
  }

  /**
   * A balance against a plan limit.
   *
   * <p>{@code remaining} is always sent together with {@code allowed} and {@code used}, because a
   * derived figure displayed alone is indistinguishable from a recorded one. That is the condition under
   * which the derivation is permitted at all, so the wire shape does not offer a way to send the
   * remainder by itself.
   *
   * <p>{@code asOf} is per-accumulator and separate from the response-level {@code coverageAsOf}:
   * balances lag coverage, and a representative quoting a deductible needs to know how stale it is
   * (FR-023).
   */
  public record AccumulatorDto(
      String type,
      String scope,
      LocalDate planYearStart,
      LocalDate planYearEnd,
      MonetaryAmountDto allowed,
      MonetaryAmountDto used,
      MonetaryAmountDto remaining,
      Instant asOf) {

    static AccumulatorDto from(com.example.eligibility.domain.model.Accumulator a) {
      return new AccumulatorDto(
          a.type().name(),
          a.scope().name(),
          a.planYear().start(),
          a.planYear().end(),
          MonetaryAmountDto.from(a.allowed()),
          MonetaryAmountDto.from(a.used()),
          MonetaryAmountDto.from(a.remaining()),
          a.asOf());
    }
  }

  public record SourceRecordRefDto(String resourceType, String resourceId, String versionId, Instant retrievedAt) {
    static SourceRecordRefDto from(SourceRecordRef r) {
      return new SourceRecordRefDto(
          r.resourceType().name(), r.resourceId(), r.versionId().orElse(null), r.retrievedAt());
    }
  }

  /**
   * A money value on the wire.
   *
   * <p>{@code available: false} means the source records no figure. Clients MUST render that as "not
   * available" and MUST NOT display it as zero, a dash, or a blank cell (FR-024). A recorded zero is
   * {@code {"available": true, "amount": "0.00", ...}} — genuinely free, which is a different claim.
   *
   * <p>{@code amount} is a decimal string rather than a JSON number: a float round-trip on a currency
   * value is a silent corruption of a figure the payer will be held to.
   */
  public record MonetaryAmountDto(boolean available, String amount, String currency, String provenance) {

    public static MonetaryAmountDto from(MonetaryAmount m) {
      if (!m.isAvailable()) {
        return new MonetaryAmountDto(false, null, null, null);
      }
      return new MonetaryAmountDto(
          true,
          m.amount().orElseThrow().toPlainString(),
          m.currency().orElseThrow().getCurrencyCode(),
          m.provenance().name());
    }
  }
}
