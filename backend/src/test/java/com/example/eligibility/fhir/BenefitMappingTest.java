package com.example.eligibility.fhir;

import static org.assertj.core.api.Assertions.assertThat;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.IParser;
import com.example.eligibility.domain.BenefitLookupResult;
import com.example.eligibility.domain.model.Accumulator;
import com.example.eligibility.domain.model.AccumulatorScope;
import com.example.eligibility.domain.model.AccumulatorType;
import com.example.eligibility.domain.model.CoveredStatus;
import com.example.eligibility.domain.model.NetworkAffiliation;
import com.example.eligibility.domain.model.Service;
import com.example.eligibility.domain.model.ServiceCode;
import com.example.eligibility.domain.model.Trilean;
import com.example.eligibility.domain.model.ids.CoverageId;
import com.example.eligibility.fhir.mapping.BenefitMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import org.hl7.fhir.r4.model.CoverageEligibilityResponse;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Mapping tests for {@code CoverageEligibilityResponse} (T106).
 *
 * <p>Every case here is a way FHIR expresses absence, and every assertion is that absence does not become
 * a number. That is the whole risk in this mapper: the wire format omits what it does not know, and the
 * natural Java reading of a missing field is a zero or a false.
 *
 * <p>Fixtures are inline text blocks so each absent element sits beside the assertion it drives. They
 * parse through the real HAPI parser, so the mapper is exercised against genuine FHIR — no server and no
 * container required.
 */
class BenefitMappingTest {

  private static IParser parser;
  private static BenefitMapper mapper;

  private static final CoverageId COVERAGE = new CoverageId("cov-delgado-active");
  private static final Service MRI =
      new Service(new ServiceCode("http://www.ama-assn.org/go/cpt", "70551"), Optional.of("MRI brain"));

  @BeforeAll
  static void setUp() {
    parser = FhirContext.forR4().newJsonParser();
    mapper = new BenefitMapper();
  }

  private static CoverageEligibilityResponse response(String json) {
    return parser.parseResource(CoverageEligibilityResponse.class, json);
  }

  private static BenefitLookupResult map(String json) {
    return mapper.toDomain(response(json), COVERAGE, MRI);
  }

  /** A complete line: copay, coinsurance, and both accumulators with allowed and used. */
  private static final String FULL =
      """
      {
        "resourceType": "CoverageEligibilityResponse",
        "id": "cer-delgado",
        "status": "active",
        "purpose": ["benefits"],
        "patient": {"reference": "Patient/pat-delgado-maria"},
        "created": "2026-08-15T02:00:00Z",
        "outcome": "complete",
        "insurer": {"reference": "Organization/payer-example-health"},
        "insurance": [{
          "coverage": {"reference": "Coverage/cov-delgado-active"},
          "inforce": true,
          "benefitPeriod": {"start": "2026-01-01", "end": "2026-12-31"},
          "item": [{
            "productOrService": {"coding": [{"system": "http://www.ama-assn.org/go/cpt", "code": "70551"}]},
            "excluded": false,
            "network": {"coding": [{"code": "in"}]},
            "authorizationRequired": true,
            "benefit": [
              {"type": {"coding": [{"code": "copay"}]}, "allowedMoney": {"value": 40.00, "currency": "USD"}},
              {"type": {"coding": [{"code": "coinsurance"}]}, "allowedUnsignedInt": 20},
              {"type": {"coding": [{"code": "deductible"}]},
               "allowedMoney": {"value": 1500.00, "currency": "USD"},
               "usedMoney": {"value": 420.00, "currency": "USD"}},
              {"type": {"coding": [{"code": "out-of-pocket"}]},
               "allowedMoney": {"value": 6000.00, "currency": "USD"},
               "usedMoney": {"value": 1310.00, "currency": "USD"}}
            ]
          }]
        }]
      }
      """;

  @Nested
  @DisplayName("a complete benefit line")
  class Complete {

    @Test
    @DisplayName("maps terms, network, prior authorization, and both accumulators")
    void mapsEverything() {
      BenefitLookupResult result = map(FULL);

      assertThat(result.kind()).isEqualTo(BenefitLookupResult.Kind.FOUND);
      var benefit = result.benefit().orElseThrow();
      assertThat(benefit.covered()).isEqualTo(CoveredStatus.COVERED);
      assertThat(benefit.network()).isEqualTo(NetworkAffiliation.IN_NETWORK);
      assertThat(benefit.copay().amount()).contains(new BigDecimal("40.00"));
      assertThat(benefit.copay().currency().orElseThrow().getCurrencyCode()).isEqualTo("USD");
      assertThat(benefit.coinsuranceRate().orElseThrow().value()).isEqualByComparingTo("20");
      assertThat(benefit.priorAuthorizationRequired()).isEqualTo(Trilean.YES);
      assertThat(result.accumulators()).hasSize(2);
    }

    @Test
    @DisplayName("as-of comes from created, parsed without a timezone shift")
    void asOfFromCreated() {
      // Read via the ISO string rather than the java.util.Date accessor, which reinterprets the instant
      // in the JVM default zone and can move a balance as-of time across midnight (FR-023).
      assertThat(map(FULL).benefit().orElseThrow().asOf()).isEqualTo(Instant.parse("2026-08-15T02:00:00Z"));
    }

    @Test
    @DisplayName("accumulators carry the benefit period as their plan year")
    void planYearFromBenefitPeriod() {
      Accumulator deductible =
          map(FULL).accumulators().stream()
              .filter(a -> a.type() == AccumulatorType.DEDUCTIBLE)
              .findFirst()
              .orElseThrow();

      assertThat(deductible.planYear().start()).isEqualTo(java.time.LocalDate.of(2026, 1, 1));
      assertThat(deductible.planYear().end()).isEqualTo(java.time.LocalDate.of(2026, 12, 31));
      assertThat(deductible.scope()).isEqualTo(AccumulatorScope.INDIVIDUAL);
      assertThat(deductible.remaining().amount()).contains(new BigDecimal("1080.00"));
    }

    @Test
    @DisplayName("the response is cited")
    void cites() {
      assertThat(map(FULL).references()).isNotEmpty();
      assertThat(map(FULL).references().iterator().next().resourceId())
          .isEqualTo("CoverageEligibilityResponse/cer-delgado");
    }
  }

  @Nested
  @DisplayName("absence never becomes a number")
  class Absence {

    /** allowedMoney with no usedMoney — the shape that must not read as "nothing consumed". */
    private static final String ALLOWED_ONLY =
        """
        {
          "resourceType": "CoverageEligibilityResponse",
          "id": "cer-kowalski",
          "status": "active",
          "purpose": ["benefits"],
          "patient": {"reference": "Patient/pat-kowalski-eva"},
          "created": "2026-08-15T02:00:00Z",
          "outcome": "complete",
          "insurance": [{
            "coverage": {"reference": "Coverage/cov-delgado-active"},
            "benefitPeriod": {"start": "2026-01-01", "end": "2026-12-31"},
            "item": [{
              "productOrService": {"coding": [{"system": "http://www.ama-assn.org/go/cpt", "code": "70551"}]},
              "benefit": [
                {"type": {"coding": [{"code": "deductible"}]}, "allowedMoney": {"value": 2000.00, "currency": "USD"}}
              ]
            }]
          }]
        }
        """;

    @Test
    @DisplayName("a missing usedMoney is not-recorded, so remaining is unavailable — not the full limit")
    void missingUsed() {
      Accumulator deductible = map(ALLOWED_ONLY).accumulators().get(0);

      assertThat(deductible.allowed().amount()).contains(new BigDecimal("2000.00"));
      assertThat(deductible.used().isAvailable()).isFalse();
      // The whole point. Reporting $2,000 available to someone who has spent $1,800 is the FR-024
      // failure in its most costly form.
      assertThat(deductible.remaining().isAvailable()).isFalse();
    }

    @Test
    @DisplayName("a missing copay line is not-recorded rather than zero")
    void missingCopay() {
      assertThat(map(ALLOWED_ONLY).benefit().orElseThrow().copay().isAvailable()).isFalse();
    }

    @Test
    @DisplayName("a missing network element is UNKNOWN rather than in-network")
    void missingNetwork() {
      // Defaulting to in-network would understate an out-of-network cost by a wide margin (FR-022).
      assertThat(map(ALLOWED_ONLY).benefit().orElseThrow().network()).isEqualTo(NetworkAffiliation.UNKNOWN);
    }

    @Test
    @DisplayName("a missing authorizationRequired is UNKNOWN rather than 'not required'")
    void missingPriorAuth() {
      assertThat(map(ALLOWED_ONLY).benefit().orElseThrow().priorAuthorizationRequired())
          .isEqualTo(Trilean.UNKNOWN);
    }

    @Test
    @DisplayName("a missing coinsurance line is absent rather than 0%")
    void missingCoinsurance() {
      // 0% coinsurance means the plan pays everything. Inferring it from silence is a promise.
      assertThat(map(ALLOWED_ONLY).benefit().orElseThrow().coinsuranceRate()).isEmpty();
    }

    @Test
    @DisplayName("a money element with no currency is not-recorded, not an assumed USD")
    void missingCurrency() {
      String noCurrency =
          """
          {
            "resourceType": "CoverageEligibilityResponse",
            "id": "cer-nocurrency",
            "status": "active",
            "purpose": ["benefits"],
            "patient": {"reference": "Patient/p"},
            "created": "2026-08-15T02:00:00Z",
            "insurance": [{
              "coverage": {"reference": "Coverage/cov-delgado-active"},
              "benefitPeriod": {"start": "2026-01-01", "end": "2026-12-31"},
              "item": [{
                "productOrService": {"coding": [{"system": "http://www.ama-assn.org/go/cpt", "code": "70551"}]},
                "benefit": [{"type": {"coding": [{"code": "copay"}]}, "allowedMoney": {"value": 40.00}}]
              }]
            }]
          }
          """;

      assertThat(map(noCurrency).benefit().orElseThrow().copay().isAvailable()).isFalse();
    }

    @Test
    @DisplayName("a benefit period with no end drops the accumulators rather than guessing a year")
    void missingBenefitPeriod() {
      String noPeriod =
          """
          {
            "resourceType": "CoverageEligibilityResponse",
            "id": "cer-noperiod",
            "status": "active",
            "purpose": ["benefits"],
            "patient": {"reference": "Patient/p"},
            "created": "2026-08-15T02:00:00Z",
            "insurance": [{
              "coverage": {"reference": "Coverage/cov-delgado-active"},
              "item": [{
                "productOrService": {"coding": [{"system": "http://www.ama-assn.org/go/cpt", "code": "70551"}]},
                "benefit": [{"type": {"coding": [{"code": "deductible"}]},
                             "allowedMoney": {"value": 1500.00, "currency": "USD"},
                             "usedMoney": {"value": 420.00, "currency": "USD"}}]
              }]
            }]
          }
          """;

      BenefitLookupResult result = map(noPeriod);

      // A balance whose plan year is unknown cannot be checked against the service date, so it is
      // withheld (FR-027). The benefit terms survive — they do not depend on the year.
      assertThat(result.kind()).isEqualTo(BenefitLookupResult.Kind.FOUND);
      assertThat(result.accumulators()).isEmpty();
    }
  }

  @Nested
  @DisplayName("exclusion versus silence")
  class ExclusionVersusSilence {

    @Test
    @DisplayName("excluded = true is NOT_COVERED, a definite answer")
    void excluded() {
      String json =
          """
          {
            "resourceType": "CoverageEligibilityResponse",
            "id": "cer-excluded",
            "status": "active",
            "purpose": ["benefits"],
            "patient": {"reference": "Patient/p"},
            "created": "2026-08-15T02:00:00Z",
            "insurance": [{
              "coverage": {"reference": "Coverage/cov-delgado-active"},
              "benefitPeriod": {"start": "2026-01-01", "end": "2026-12-31"},
              "item": [{
                "productOrService": {"coding": [{"system": "http://www.ama-assn.org/go/cpt", "code": "70551"}]},
                "excluded": true,
                "network": {"coding": [{"code": "in"}]}
              }]
            }]
          }
          """;

      BenefitLookupResult result = map(json);

      assertThat(result.kind()).isEqualTo(BenefitLookupResult.Kind.NOT_COVERED);
      assertThat(result.benefit().orElseThrow().covered()).isEqualTo(CoveredStatus.NOT_COVERED);
      assertThat(result.references()).isNotEmpty();
    }

    @Test
    @DisplayName("no item for the service is UNAVAILABLE, not NOT_COVERED")
    void noMatchingItem() {
      String json =
          """
          {
            "resourceType": "CoverageEligibilityResponse",
            "id": "cer-other-service",
            "status": "active",
            "purpose": ["benefits"],
            "patient": {"reference": "Patient/p"},
            "created": "2026-08-15T02:00:00Z",
            "insurance": [{
              "coverage": {"reference": "Coverage/cov-delgado-active"},
              "benefitPeriod": {"start": "2026-01-01", "end": "2026-12-31"},
              "item": [{
                "productOrService": {"coding": [{"system": "http://www.ama-assn.org/go/cpt", "code": "99213"}]},
                "excluded": false
              }]
            }]
          }
          """;

      // The distinction FR-025 exists for. "We hold no benefit line for an MRI" must not be relayed as
      // "your plan does not cover MRIs".
      assertThat(map(json).kind()).isEqualTo(BenefitLookupResult.Kind.UNAVAILABLE);
    }

    @Test
    @DisplayName("a response about a different coverage is UNAVAILABLE for this one")
    void differentCoverage() {
      String json =
          """
          {
            "resourceType": "CoverageEligibilityResponse",
            "id": "cer-secondary",
            "status": "active",
            "purpose": ["benefits"],
            "patient": {"reference": "Patient/p"},
            "created": "2026-08-15T02:00:00Z",
            "insurance": [{
              "coverage": {"reference": "Coverage/cov-schmidt-secondary"},
              "benefitPeriod": {"start": "2026-01-01", "end": "2026-12-31"},
              "item": [{
                "productOrService": {"coding": [{"system": "http://www.ama-assn.org/go/cpt", "code": "70551"}]},
                "benefit": [{"type": {"coding": [{"code": "copay"}]}, "allowedMoney": {"value": 75.00, "currency": "USD"}}]
              }]
            }]
          }
          """;

      // Quoting the secondary plan's $75 copay while reporting the primary's coverage would give the
      // member a figure from a policy the determination is not about (FR-026).
      assertThat(map(json).kind()).isEqualTo(BenefitLookupResult.Kind.UNAVAILABLE);
    }

    @Test
    @DisplayName("a service code matching on digits but not system does not match")
    void systemMustMatch() {
      String json =
          """
          {
            "resourceType": "CoverageEligibilityResponse",
            "id": "cer-wrong-system",
            "status": "active",
            "purpose": ["benefits"],
            "patient": {"reference": "Patient/p"},
            "created": "2026-08-15T02:00:00Z",
            "insurance": [{
              "coverage": {"reference": "Coverage/cov-delgado-active"},
              "benefitPeriod": {"start": "2026-01-01", "end": "2026-12-31"},
              "item": [{
                "productOrService": {"coding": [{"system": "http://example.org/local-codes", "code": "70551"}]},
                "benefit": [{"type": {"coding": [{"code": "copay"}]}, "allowedMoney": {"value": 5.00, "currency": "USD"}}]
              }]
            }]
          }
          """;

      assertThat(map(json).kind()).isEqualTo(BenefitLookupResult.Kind.UNAVAILABLE);
    }
  }

  @Nested
  @DisplayName("wrong-type values are refused rather than coerced")
  class WrongTypes {

    @Test
    @DisplayName("a copay expressed as an unsigned integer is not read as dollars")
    void copayAsUnsignedInt() {
      String json =
          """
          {
            "resourceType": "CoverageEligibilityResponse",
            "id": "cer-int-copay",
            "status": "active",
            "purpose": ["benefits"],
            "patient": {"reference": "Patient/p"},
            "created": "2026-08-15T02:00:00Z",
            "insurance": [{
              "coverage": {"reference": "Coverage/cov-delgado-active"},
              "benefitPeriod": {"start": "2026-01-01", "end": "2026-12-31"},
              "item": [{
                "productOrService": {"coding": [{"system": "http://www.ama-assn.org/go/cpt", "code": "70551"}]},
                "benefit": [{"type": {"coding": [{"code": "copay"}]}, "allowedUnsignedInt": 3}]
              }]
            }]
          }
          """;

      // "3" here plausibly means three visits, not three dollars. Rendering it as $3.00 would quote a
      // figure the payer never stated.
      assertThat(map(json).benefit().orElseThrow().copay().isAvailable()).isFalse();
    }

    @Test
    @DisplayName("a coinsurance expressed as money is not read as a percentage")
    void coinsuranceAsMoney() {
      String json =
          """
          {
            "resourceType": "CoverageEligibilityResponse",
            "id": "cer-money-coins",
            "status": "active",
            "purpose": ["benefits"],
            "patient": {"reference": "Patient/p"},
            "created": "2026-08-15T02:00:00Z",
            "insurance": [{
              "coverage": {"reference": "Coverage/cov-delgado-active"},
              "benefitPeriod": {"start": "2026-01-01", "end": "2026-12-31"},
              "item": [{
                "productOrService": {"coding": [{"system": "http://www.ama-assn.org/go/cpt", "code": "70551"}]},
                "benefit": [{"type": {"coding": [{"code": "coinsurance"}]},
                             "allowedMoney": {"value": 20.00, "currency": "USD"}}]
              }]
            }]
          }
          """;

      assertThat(map(json).benefit().orElseThrow().coinsuranceRate()).isEmpty();
    }

    @Test
    @DisplayName("an out-of-network line maps to OUT_OF_NETWORK")
    void outOfNetwork() {
      String json =
          """
          {
            "resourceType": "CoverageEligibilityResponse",
            "id": "cer-oon",
            "status": "active",
            "purpose": ["benefits"],
            "patient": {"reference": "Patient/p"},
            "created": "2026-08-15T02:00:00Z",
            "insurance": [{
              "coverage": {"reference": "Coverage/cov-delgado-active"},
              "benefitPeriod": {"start": "2026-01-01", "end": "2026-12-31"},
              "item": [{
                "productOrService": {"coding": [{"system": "http://www.ama-assn.org/go/cpt", "code": "70551"}]},
                "network": {"coding": [{"code": "out"}]},
                "benefit": [{"type": {"coding": [{"code": "copay"}]}, "allowedMoney": {"value": 250.00, "currency": "USD"}}]
              }]
            }]
          }
          """;

      assertThat(map(json).benefit().orElseThrow().network()).isEqualTo(NetworkAffiliation.OUT_OF_NETWORK);
    }

    @Test
    @DisplayName("a family unit maps to FAMILY scope")
    void familyScope() {
      String json =
          """
          {
            "resourceType": "CoverageEligibilityResponse",
            "id": "cer-family",
            "status": "active",
            "purpose": ["benefits"],
            "patient": {"reference": "Patient/p"},
            "created": "2026-08-15T02:00:00Z",
            "insurance": [{
              "coverage": {"reference": "Coverage/cov-delgado-active"},
              "benefitPeriod": {"start": "2026-01-01", "end": "2026-12-31"},
              "item": [{
                "productOrService": {"coding": [{"system": "http://www.ama-assn.org/go/cpt", "code": "70551"}]},
                "unit": {"coding": [{"code": "family"}]},
                "benefit": [{"type": {"coding": [{"code": "deductible"}]},
                             "allowedMoney": {"value": 3000.00, "currency": "USD"},
                             "usedMoney": {"value": 900.00, "currency": "USD"}}]
              }]
            }]
          }
          """;

      // An individual balance presented as a family one overstates what is left for the household.
      assertThat(map(json).accumulators().get(0).scope()).isEqualTo(AccumulatorScope.FAMILY);
    }
  }

  @Test
  @DisplayName("a null response maps to unavailable rather than throwing")
  void nullResponse() {
    assertThat(mapper.toDomain(null, COVERAGE, MRI).kind()).isEqualTo(BenefitLookupResult.Kind.UNAVAILABLE);
  }
}
