package com.example.eligibility.api.dto;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

/**
 * Query Mode request body, matching {@code contracts/rest-api.yaml} (T056).
 *
 * <p>Only {@code serviceDate} is bean-validated. The identifying-criteria rule (FR-008) is
 * deliberately <em>not</em> expressed as annotations: it is a disjunction — a member identifier, or a
 * family name together with a birth date — which bean validation states awkwardly, and which needs to
 * report <em>which</em> criteria are missing rather than that the request is invalid. That lives in
 * {@code MemberSearch.isSufficient()} so both modes share one rule.
 *
 * @param selectedMemberId resolves a prior {@code MULTIPLE_MEMBER_MATCH} to a single member (FR-009)
 * @param serviceCode when present, benefit detail is returned (FR-011)
 */
public record SearchRequest(
    String memberId,
    String familyName,
    String givenName,
    LocalDate birthDate,
    String payerId,
    @NotNull(message = "serviceDate is required") LocalDate serviceDate,
    ServiceCodeDto serviceCode,
    String selectedMemberId) {

  /** A coded procedure or service type. */
  public record ServiceCodeDto(String system, String code, String display) {}
}
