package com.example.eligibility.fhir.mapping;

import com.example.eligibility.domain.model.CoveragePeriod;
import com.example.eligibility.domain.model.CoverageStatus;
import com.example.eligibility.domain.model.FhirResourceType;
import com.example.eligibility.domain.model.NetworkAffiliation;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.SubscriberRelationship;
import com.example.eligibility.domain.model.ids.CoverageId;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.domain.model.ids.PayerId;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import org.hl7.fhir.r4.model.Period;
import org.springframework.stereotype.Component;

/**
 * Maps FHIR {@code Coverage} to the domain type (T052).
 *
 * <p>Two mappings here decide whether a covered member is told they are covered, and both are easy to
 * get wrong in the same direction:
 *
 * <ul>
 *   <li><strong>An absent {@code period.end} is open-ended, not expired.</strong> Mapping it to "some
 *       past date" or rejecting the record would report an actively covered retiree as uncovered.
 *   <li><strong>An absent {@code order} defaults to primary (1), not to last.</strong> Most coverages
 *       carry no order because most members hold exactly one; defaulting them to the back of the queue
 *       would make the sole coverage look secondary.
 * </ul>
 */
@Component
public class CoverageMapper {

  public com.example.eligibility.domain.model.Coverage toDomain(
      org.hl7.fhir.r4.model.Coverage fhir, MemberId member) {

    if (fhir == null) {
      throw new FhirMappingException("Coverage resource is null");
    }

    return new com.example.eligibility.domain.model.Coverage(
        new CoverageId(fhir.getIdElement().getIdPart()),
        member,
        payer(fhir),
        classValue(fhir, "plan").orElse("UNKNOWN"),
        className(fhir, "plan").orElse("Unknown plan"),
        classValue(fhir, "group"),
        status(fhir),
        period(fhir),
        relationship(fhir),
        precedence(fhir),
        network(fhir));
  }

  public SourceRecordRef reference(org.hl7.fhir.r4.model.Coverage fhir, Instant retrievedAt) {
    return new SourceRecordRef(
        FhirResourceType.COVERAGE,
        fhir.getIdElement().toUnqualifiedVersionless().getValue(),
        Optional.ofNullable(fhir.getIdElement().getVersionIdPart()),
        retrievedAt);
  }

  private static CoverageStatus status(org.hl7.fhir.r4.model.Coverage fhir) {
    if (fhir.getStatus() == null) {
      // A coverage with no status cannot be judged active or inactive, and guessing either way is a
      // determination about someone's healthcare.
      throw new FhirMappingException("Coverage has no status");
    }
    return switch (fhir.getStatus()) {
      case ACTIVE -> CoverageStatus.ACTIVE;
      case CANCELLED -> CoverageStatus.CANCELLED;
      case DRAFT -> CoverageStatus.DRAFT;
      default -> CoverageStatus.ENTERED_IN_ERROR;
    };
  }

  private static CoveragePeriod period(org.hl7.fhir.r4.model.Coverage fhir) {
    Period p = fhir.getPeriod();
    if (p == null || p.getStartElement() == null || p.getStartElement().getValueAsString() == null) {
      throw new FhirMappingException("Coverage has no period start, so it cannot be evaluated against a date");
    }
    LocalDate start = parseDate(p.getStartElement().getValueAsString(), "period.start");

    String endIso = p.getEndElement() == null ? null : p.getEndElement().getValueAsString();
    if (endIso == null || endIso.isBlank()) {
      // Open-ended. NOT expired — see the class comment.
      return CoveragePeriod.openEnded(start);
    }
    return CoveragePeriod.closed(start, parseDate(endIso, "period.end"));
  }

  private static LocalDate parseDate(String iso, String field) {
    try {
      return LocalDate.parse(iso);
    } catch (java.time.format.DateTimeParseException e) {
      throw new FhirMappingException("Coverage " + field + " is not a full calendar date: " + iso, e);
    }
  }

  private static PayerId payer(org.hl7.fhir.r4.model.Coverage fhir) {
    return fhir.getPayor().stream()
        .map(ref -> ref.getReferenceElement().getIdPart())
        .filter(id -> id != null && !id.isBlank())
        .findFirst()
        .map(PayerId::new)
        .orElseThrow(
            () ->
                // Without a payer we cannot apply the representative's authorization scope, and
                // showing coverage we cannot scope would breach FR-029.
                new FhirMappingException("Coverage has no payor, so authorization scope cannot be applied"));
  }

  private static int precedence(org.hl7.fhir.r4.model.Coverage fhir) {
    return fhir.hasOrder() && fhir.getOrder() > 0 ? fhir.getOrder() : 1;
  }

  private static NetworkAffiliation network(org.hl7.fhir.r4.model.Coverage fhir) {
    String value = fhir.getNetwork();
    if (value == null || value.isBlank()) {
      return NetworkAffiliation.UNKNOWN;
    }
    String normalised = value.trim().toUpperCase(java.util.Locale.ROOT);
    if (normalised.startsWith("IN")) {
      return NetworkAffiliation.IN_NETWORK;
    }
    if (normalised.startsWith("OUT")) {
      return NetworkAffiliation.OUT_OF_NETWORK;
    }
    // An unrecognised value is UNKNOWN rather than a guess: presenting out-of-network terms as
    // in-network misquotes the member (FR-022).
    return NetworkAffiliation.UNKNOWN;
  }

  private static SubscriberRelationship relationship(org.hl7.fhir.r4.model.Coverage fhir) {
    if (!fhir.hasRelationship() || fhir.getRelationship().getCoding().isEmpty()) {
      return SubscriberRelationship.OTHER;
    }
    String code = fhir.getRelationship().getCodingFirstRep().getCode();
    if (code == null) {
      return SubscriberRelationship.OTHER;
    }
    return switch (code.toLowerCase(java.util.Locale.ROOT)) {
      case "self" -> SubscriberRelationship.SELF;
      case "spouse" -> SubscriberRelationship.SPOUSE;
      case "child" -> SubscriberRelationship.CHILD;
      default -> SubscriberRelationship.OTHER;
    };
  }

  private static Optional<String> classValue(org.hl7.fhir.r4.model.Coverage fhir, String type) {
    return fhir.getClass_().stream()
        .filter(c -> c.hasType() && type.equals(c.getType().getCodingFirstRep().getCode()))
        .map(org.hl7.fhir.r4.model.Coverage.ClassComponent::getValue)
        .filter(v -> v != null && !v.isBlank())
        .findFirst();
  }

  private static Optional<String> className(org.hl7.fhir.r4.model.Coverage fhir, String type) {
    return fhir.getClass_().stream()
        .filter(c -> c.hasType() && type.equals(c.getType().getCodingFirstRep().getCode()))
        .map(org.hl7.fhir.r4.model.Coverage.ClassComponent::getName)
        .filter(v -> v != null && !v.isBlank())
        .findFirst();
  }
}
