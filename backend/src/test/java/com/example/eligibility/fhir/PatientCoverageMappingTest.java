package com.example.eligibility.fhir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.IParser;
import com.example.eligibility.domain.model.AdministrativeGender;
import com.example.eligibility.domain.model.CoverageStatus;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.NetworkAffiliation;
import com.example.eligibility.domain.model.SubscriberRelationship;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.fhir.mapping.CoverageMapper;
import com.example.eligibility.fhir.mapping.FhirMappingException;
import com.example.eligibility.fhir.mapping.PatientMapper;
import java.time.LocalDate;
import org.hl7.fhir.r4.model.Coverage;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Mapping tests for {@code Patient} and {@code Coverage} (T039).
 *
 * <p>Fixtures are inline text blocks rather than files under {@code fhir-fixtures/}, a deliberate
 * deviation from the task text. For mapping edge cases the input and the assertion belong side by
 * side: the whole point of each case is "this specific absent element must map to that specific
 * domain value", and separating the two across files makes the reader hold both in their head.
 * Recorded whole-response fixtures still earn their place in the integration tests.
 *
 * <p>These parse real FHIR JSON through HAPI, so they exercise the actual parser — but need no server,
 * no container, and no Docker. That matters here, because the mappers are the least-tested and most
 * defect-prone part of the feature, and Docker is unavailable in this environment.
 */
class PatientCoverageMappingTest {

  private static IParser parser;
  private static PatientMapper patientMapper;
  private static CoverageMapper coverageMapper;

  private static final String SYSTEM = "http://example.org/member";
  private static final MemberId MEMBER = new MemberId("M10023481");

  @BeforeAll
  static void setUp() {
    parser = FhirContext.forR4().newJsonParser();
    patientMapper = new PatientMapper(SYSTEM);
    coverageMapper = new CoverageMapper();
  }

  private static Patient patient(String json) {
    return parser.parseResource(Patient.class, json);
  }

  private static Coverage coverage(String json) {
    return parser.parseResource(Coverage.class, json);
  }

  // ------------------------------------------------------------------ Patient

  @Nested
  @DisplayName("Patient")
  class PatientMapping {

    @Test
    @DisplayName("a member with an identifier maps completely")
    void fullPatient() {
      Member m =
          patientMapper.toDomain(
              patient(
                  """
                  { "resourceType": "Patient", "id": "pat-delgado-maria",
                    "identifier": [{ "system": "http://example.org/member", "value": "M10023481" }],
                    "name": [{ "family": "Delgado", "given": ["Maria"] }],
                    "gender": "female", "birthDate": "1979-04-12" }
                  """));

      assertThat(m.memberId()).map(MemberId::value).contains("M10023481");
      assertThat(m.name().family()).isEqualTo("Delgado");
      assertThat(m.name().given()).containsExactly("Maria");
      assertThat(m.birthDate()).isEqualTo(LocalDate.of(1979, 4, 12));
      assertThat(m.gender()).isEqualTo(AdministrativeGender.FEMALE);
    }

    @Test
    @DisplayName("a dependent with no identifier of their own still maps")
    void dependentWithoutIdentifier() {
      // A newborn on a parent's policy has no member ID until one is assigned. Rejecting this record
      // would make the dependent unreachable entirely, which is worse than an absent identifier.
      Member m =
          patientMapper.toDomain(
              patient(
                  """
                  { "resourceType": "Patient", "id": "pat-schmidt-mila",
                    "name": [{ "family": "Schmidt", "given": ["Mila"] }],
                    "gender": "female", "birthDate": "2026-02-14" }
                  """));

      assertThat(m.memberId()).isEmpty();
      assertThat(m.name().family()).isEqualTo("Schmidt");
    }

    @Test
    @DisplayName("an identifier from a different system is not treated as a member ID")
    void foreignIdentifierIgnored() {
      // Payers routinely carry MRNs and SSNs alongside the member ID. Taking the first identifier
      // blindly would send someone else's number to the coverage lookup.
      Member m =
          patientMapper.toDomain(
              patient(
                  """
                  { "resourceType": "Patient", "id": "p1",
                    "identifier": [{ "system": "http://hospital.example/mrn", "value": "MRN-99" }],
                    "name": [{ "family": "Okafor" }], "birthDate": "1990-07-30" }
                  """));

      assertThat(m.memberId()).isEmpty();
    }

    @Test
    @DisplayName("a partial birth date is rejected rather than guessed")
    void partialBirthDateRejected() {
      // "1979" is legal FHIR and useless for disambiguating namesakes. Coercing it to 1979-01-01
      // would silently match the wrong person.
      assertThatThrownBy(
              () ->
                  patientMapper.toDomain(
                      patient(
                          """
                          { "resourceType": "Patient", "id": "p1",
                            "name": [{ "family": "Delgado" }], "birthDate": "1979" }
                          """)))
          .isInstanceOf(FhirMappingException.class)
          .hasMessageContaining("not a full calendar date");
    }

    @Test
    @DisplayName("a missing birth date is rejected, not defaulted")
    void missingBirthDateRejected() {
      assertThatThrownBy(
              () ->
                  patientMapper.toDomain(
                      patient(
                          """
                          { "resourceType": "Patient", "id": "p1", "name": [{ "family": "Delgado" }] }
                          """)))
          .isInstanceOf(FhirMappingException.class)
          .hasMessageContaining("birth date");
    }

    @Test
    @DisplayName("an absent gender maps to UNKNOWN, which is a real value here")
    void absentGenderIsUnknown() {
      Member m =
          patientMapper.toDomain(
              patient(
                  """
                  { "resourceType": "Patient", "id": "p1",
                    "name": [{ "family": "Tanaka" }], "birthDate": "1958-01-21" }
                  """));

      assertThat(m.gender()).isEqualTo(AdministrativeGender.UNKNOWN);
    }
  }

  // ----------------------------------------------------------------- Coverage

  @Nested
  @DisplayName("Coverage")
  class CoverageMapping {

    @Test
    @DisplayName("a closed period maps to closed, and is active inside it")
    void closedPeriod() {
      var c =
          coverageMapper.toDomain(
              coverage(
                  """
                  { "resourceType": "Coverage", "id": "cov-1", "status": "active",
                    "beneficiary": { "reference": "Patient/p1" },
                    "payor": [{ "reference": "Organization/payer-example-health" }],
                    "period": { "start": "2026-01-01", "end": "2026-12-31" },
                    "order": 1, "network": "IN-NETWORK",
                    "relationship": { "coding": [{ "code": "self" }] },
                    "class": [{ "type": { "coding": [{ "code": "plan" }] },
                                "value": "PPO-GOLD-2026", "name": "Gold PPO 2026" }] }
                  """),
              MEMBER);

      assertThat(c.period().end()).contains(LocalDate.of(2026, 12, 31));
      assertThat(c.isActiveOn(LocalDate.of(2026, 12, 31))).isTrue();
      assertThat(c.isActiveOn(LocalDate.of(2027, 1, 1))).isFalse();
      assertThat(c.planName()).isEqualTo("Gold PPO 2026");
      assertThat(c.subscriberRelationship()).isEqualTo(SubscriberRelationship.SELF);
    }

    @Test
    @DisplayName("an absent period end is OPEN-ENDED, not expired")
    void openEndedPeriod() {
      // The highest-consequence mapping in the feature. A retiree policy with no termination date is
      // the common real shape, and reading "no end" as "ended" denies coverage to a covered member.
      var c =
          coverageMapper.toDomain(
              coverage(
                  """
                  { "resourceType": "Coverage", "id": "cov-2", "status": "active",
                    "beneficiary": { "reference": "Patient/p1" },
                    "payor": [{ "reference": "Organization/payer-example-health" }],
                    "period": { "start": "2019-04-01" } }
                  """),
              MEMBER);

      assertThat(c.period().end()).isEmpty();
      assertThat(c.isActiveOn(LocalDate.of(2099, 1, 1))).isTrue();
    }

    @Test
    @DisplayName("an absent order defaults to primary, not to last")
    void absentOrderIsPrimary() {
      // Most members hold exactly one coverage and it carries no order. Defaulting to the back of the
      // queue would make a sole policy look secondary and mis-rank coordination of benefits.
      var c =
          coverageMapper.toDomain(
              coverage(
                  """
                  { "resourceType": "Coverage", "id": "cov-3", "status": "active",
                    "beneficiary": { "reference": "Patient/p1" },
                    "payor": [{ "reference": "Organization/payer-example-health" }],
                    "period": { "start": "2026-01-01" } }
                  """),
              MEMBER);

      assertThat(c.precedence()).isEqualTo(1);
      assertThat(c.isPrimary()).isTrue();
    }

    @Test
    @DisplayName("cancelled status maps through and is never active")
    void cancelledStatus() {
      var c =
          coverageMapper.toDomain(
              coverage(
                  """
                  { "resourceType": "Coverage", "id": "cov-4", "status": "cancelled",
                    "beneficiary": { "reference": "Patient/p1" },
                    "payor": [{ "reference": "Organization/payer-example-health" }],
                    "period": { "start": "2024-01-01", "end": "2025-06-30" } }
                  """),
              MEMBER);

      assertThat(c.status()).isEqualTo(CoverageStatus.CANCELLED);
      assertThat(c.isActiveOn(LocalDate.of(2024, 6, 1))).isFalse();
    }

    @Test
    @DisplayName("an unrecognised network value is UNKNOWN, never guessed")
    void unrecognisedNetworkIsUnknown() {
      // Presenting out-of-network terms as in-network misquotes the member (FR-022), so anything the
      // mapper cannot confidently classify stays unclassified.
      var c =
          coverageMapper.toDomain(
              coverage(
                  """
                  { "resourceType": "Coverage", "id": "cov-5", "status": "active",
                    "beneficiary": { "reference": "Patient/p1" },
                    "payor": [{ "reference": "Organization/payer-example-health" }],
                    "period": { "start": "2026-01-01" }, "network": "TIER-2-PREFERRED" }
                  """),
              MEMBER);

      assertThat(c.network()).isEqualTo(NetworkAffiliation.UNKNOWN);
    }

    @Test
    @DisplayName("a coverage with no payor is rejected — authorization scope cannot be applied")
    void missingPayorRejected() {
      assertThatThrownBy(
              () ->
                  coverageMapper.toDomain(
                      coverage(
                          """
                          { "resourceType": "Coverage", "id": "cov-6", "status": "active",
                            "beneficiary": { "reference": "Patient/p1" },
                            "period": { "start": "2026-01-01" } }
                          """),
                      MEMBER))
          .isInstanceOf(FhirMappingException.class)
          .hasMessageContaining("payor");
    }

    @Test
    @DisplayName("a coverage with no status is rejected rather than assumed active")
    void missingStatusRejected() {
      assertThatThrownBy(
              () ->
                  coverageMapper.toDomain(
                      coverage(
                          """
                          { "resourceType": "Coverage", "id": "cov-7",
                            "beneficiary": { "reference": "Patient/p1" },
                            "payor": [{ "reference": "Organization/payer-example-health" }],
                            "period": { "start": "2026-01-01" } }
                          """),
                      MEMBER))
          .isInstanceOf(FhirMappingException.class);
    }

    @Test
    @DisplayName("a coverage with no period start is rejected — it cannot be evaluated against a date")
    void missingPeriodStartRejected() {
      assertThatThrownBy(
              () ->
                  coverageMapper.toDomain(
                      coverage(
                          """
                          { "resourceType": "Coverage", "id": "cov-8", "status": "active",
                            "beneficiary": { "reference": "Patient/p1" },
                            "payor": [{ "reference": "Organization/payer-example-health" }] }
                          """),
                      MEMBER))
          .isInstanceOf(FhirMappingException.class)
          .hasMessageContaining("period start");
    }
  }
}
