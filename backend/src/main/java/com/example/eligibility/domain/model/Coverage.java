package com.example.eligibility.domain.model;

import com.example.eligibility.domain.model.ids.CoverageId;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.domain.model.ids.PayerId;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

/**
 * The relationship between a member and a plan.
 *
 * @param precedence from FHIR {@code Coverage.order}; lower is primary (FR-026)
 */
public record Coverage(
    CoverageId coverageId,
    MemberId member,
    PayerId payer,
    String planId,
    String planName,
    Optional<String> groupNumber,
    CoverageStatus status,
    CoveragePeriod period,
    SubscriberRelationship subscriberRelationship,
    int precedence,
    NetworkAffiliation network) {

  public Coverage {
    Objects.requireNonNull(coverageId, "coverageId");
    Objects.requireNonNull(member, "member");
    Objects.requireNonNull(payer, "payer");
    Objects.requireNonNull(planId, "planId");
    Objects.requireNonNull(planName, "planName");
    Objects.requireNonNull(groupNumber, "groupNumber");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(period, "period");
    Objects.requireNonNull(subscriberRelationship, "subscriberRelationship");
    Objects.requireNonNull(network, "network");
    if (precedence < 1) {
      throw new IllegalArgumentException("precedence must be >= 1, got " + precedence);
    }
  }

  /**
   * Whether this coverage is in force on the given date. The single predicate behind FR-001, and the
   * most-tested method in the codebase.
   *
   * <p>Both bounds are inclusive, and an absent period end means open-ended rather than expired. Each
   * of those is a way to tell a covered member they are not covered, which is why the rule lives in
   * one expression in one place rather than as a condition repeated at call sites.
   */
  public boolean isActiveOn(LocalDate date) {
    Objects.requireNonNull(date, "date");
    return status == CoverageStatus.ACTIVE && period.contains(date);
  }

  public boolean isPrimary() {
    return precedence == 1;
  }
}
