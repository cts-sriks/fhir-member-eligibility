package com.example.eligibility.fhir.mapping;

import com.example.eligibility.domain.model.AdministrativeGender;
import com.example.eligibility.domain.model.FhirResourceType;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.PersonName;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.ids.MemberId;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.hl7.fhir.r4.model.HumanName;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Patient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Maps FHIR {@code Patient} to the domain {@link Member} (T051).
 *
 * <p>This is the anti-corruption boundary. FHIR makes nearly every element optional and repeating; the
 * domain does not. Resolving that here is the whole point — otherwise every determination rule would
 * carry null checks for data the engine has no way to act on anyway.
 *
 * <p>Absence is handled deliberately rather than defaulted. A patient with no identifier is a real
 * shape (a dependent reachable only through the subscriber), so {@code memberId} is optional; a
 * patient with no birth date cannot be safely disambiguated from a namesake, so that is a mapping
 * failure rather than a null.
 */
@Component
public class PatientMapper {

  private final String memberIdSystem;

  public PatientMapper(
      @Value("${eligibility.fhir.member-id-system:http://example.org/member}") String memberIdSystem) {
    this.memberIdSystem = memberIdSystem;
  }

  public Member toDomain(Patient patient) {
    if (patient == null) {
      throw new FhirMappingException("Patient resource is null");
    }

    LocalDate birthDate = birthDate(patient);
    return new Member(
        memberId(patient), name(patient), birthDate, gender(patient), Optional.empty());
  }

  public SourceRecordRef reference(Patient patient, Instant retrievedAt) {
    return new SourceRecordRef(
        FhirResourceType.PATIENT,
        patient.getIdElement().toUnqualifiedVersionless().getValue(),
        Optional.ofNullable(patient.getIdElement().getVersionIdPart()),
        retrievedAt);
  }

  private Optional<MemberId> memberId(Patient patient) {
    // Absent for a dependent with no identifier of their own — a real shape, not an error.
    return patient.getIdentifier().stream()
        .filter(i -> memberIdSystem.equals(i.getSystem()))
        .map(Identifier::getValue)
        .filter(v -> v != null && !v.isBlank())
        .findFirst()
        .map(MemberId::new);
  }

  private static PersonName name(Patient patient) {
    HumanName fhirName =
        patient.getName().stream()
            .filter(n -> n.getFamily() != null && !n.getFamily().isBlank())
            .findFirst()
            .orElseThrow(() -> new FhirMappingException("Patient has no usable family name"));

    List<String> given = fhirName.getGiven().stream().map(org.hl7.fhir.r4.model.StringType::getValue).toList();
    return new PersonName(fhirName.getFamily(), given);
  }

  private static LocalDate birthDate(Patient patient) {
    // Read as the ISO string rather than java.util.Date: the Date form carries a JVM-default timezone
    // that can shift a birth date by a day, and a birth date off by one breaks disambiguation between
    // two members who genuinely share a name.
    String iso = patient.getBirthDateElement().getValueAsString();
    if (iso == null || iso.isBlank()) {
      throw new FhirMappingException("Patient has no birth date, so candidates cannot be disambiguated");
    }
    try {
      return LocalDate.parse(iso);
    } catch (java.time.format.DateTimeParseException e) {
      // A partial date ("1979" or "1979-04") is legal FHIR but useless for matching a member.
      throw new FhirMappingException("Patient birth date is not a full calendar date: " + iso, e);
    }
  }

  private static AdministrativeGender gender(Patient patient) {
    if (patient.getGender() == null) {
      return AdministrativeGender.UNKNOWN;
    }
    return switch (patient.getGender()) {
      case MALE -> AdministrativeGender.MALE;
      case FEMALE -> AdministrativeGender.FEMALE;
      case OTHER -> AdministrativeGender.OTHER;
      default -> AdministrativeGender.UNKNOWN;
    };
  }
}
