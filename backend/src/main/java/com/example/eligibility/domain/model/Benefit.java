package com.example.eligibility.domain.model;

import com.example.eligibility.domain.model.ids.CoverageId;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** What a plan pays for one service under one coverage. */
public record Benefit(
    CoverageId coverageId,
    Service service,
    CoveredStatus covered,
    NetworkAffiliation network,
    MonetaryAmount copay,
    Optional<Percentage> coinsuranceRate,
    Trilean priorAuthorizationRequired,
    Instant asOf) {

  public Benefit {
    Objects.requireNonNull(coverageId, "coverageId");
    Objects.requireNonNull(service, "service");
    Objects.requireNonNull(covered, "covered");
    Objects.requireNonNull(network, "network");
    Objects.requireNonNull(copay, "copay");
    Objects.requireNonNull(coinsuranceRate, "coinsuranceRate");
    Objects.requireNonNull(priorAuthorizationRequired, "priorAuthorizationRequired");
    Objects.requireNonNull(asOf, "asOf");
  }
}
