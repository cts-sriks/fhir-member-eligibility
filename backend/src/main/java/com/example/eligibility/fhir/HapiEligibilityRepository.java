package com.example.eligibility.fhir;

import ca.uhn.fhir.rest.client.api.IGenericClient;
import ca.uhn.fhir.rest.gclient.TokenClientParam;
import com.example.eligibility.api.SourceUnavailableException;
import com.example.eligibility.domain.BenefitLookupResult;
import com.example.eligibility.domain.EligibilityRepository;
import com.example.eligibility.domain.MemberSearch;
import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.Service;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.ids.CoverageId;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.fhir.mapping.CoverageMapper;
import com.example.eligibility.fhir.mapping.PatientMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Patient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

/**
 * The FHIR-backed implementation of the domain port (T053).
 *
 * <p><strong>Read-only.</strong> This class calls {@code search} and nothing else. There is no
 * {@code create}, {@code update}, or {@code delete} anywhere in it, and {@code ReadOnlyArchTest}
 * fails the build if one appears.
 *
 * <p>The most consequential behaviour here is not retrieval but <em>error discrimination</em>: an
 * empty result and an unreachable server must never be confused. An empty bundle means the member
 * does not exist; a transport failure means we do not know. Reporting the second as the first tells a
 * representative "no such member" during an outage, and they will repeat it to a caller (FR-036).
 *
 * <p>Disabled under the {@code db} profile, where
 * {@link com.example.eligibility.db.SqlServerEligibilityRepository} takes its place. Exactly one
 * implementation of the port exists at any time — two would mean the two modes could be reading different
 * data without anyone noticing.
 */
@Repository
@org.springframework.context.annotation.Profile("!db")
public class HapiEligibilityRepository implements EligibilityRepository {

  private final IGenericClient client;
  private final PatientMapper patientMapper;
  private final CoverageMapper coverageMapper;
  private final com.example.eligibility.fhir.mapping.BenefitMapper benefitMapper;
  private final String memberIdSystem;
  private final int maxCandidates;

  public HapiEligibilityRepository(
      IGenericClient client,
      PatientMapper patientMapper,
      CoverageMapper coverageMapper,
      com.example.eligibility.fhir.mapping.BenefitMapper benefitMapper,
      @Value("${eligibility.fhir.member-id-system:http://example.org/member}") String memberIdSystem,
      @Value("${eligibility.fhir.max-candidates:25}") int maxCandidates) {
    this.client = client;
    this.patientMapper = patientMapper;
    this.coverageMapper = coverageMapper;
    this.benefitMapper = benefitMapper;
    this.memberIdSystem = memberIdSystem;
    this.maxCandidates = maxCandidates;
  }

  @Override
  public List<Member> findMembers(MemberSearch search) {
    // The sufficiency rule is the caller's to enforce (FR-008); reaching here with an underspecified
    // search would mean a broad scan, so fail loudly rather than quietly returning half the membership.
    if (!search.isSufficient()) {
      throw new IllegalArgumentException("findMembers called with insufficient criteria: " + search.missingCriteria());
    }

    Bundle bundle = executeSearch(buildMemberQuery(search));

    List<Member> members = new ArrayList<>();
    for (Bundle.BundleEntryComponent entry : bundle.getEntry()) {
      if (entry.getResource() instanceof Patient patient) {
        members.add(patientMapper.toDomain(patient));
      }
    }
    return List.copyOf(members);
  }

  @Override
  public List<Coverage> findCoverages(MemberId memberId) {
    Bundle bundle =
        executeSearch(
            client
                .search()
                .forResource(org.hl7.fhir.r4.model.Coverage.class)
                .where(
                    new TokenClientParam("beneficiary.identifier")
                        .exactly()
                        .systemAndCode(memberIdSystem, memberId.value()))
                .returnBundle(Bundle.class));

    List<Coverage> coverages = new ArrayList<>();
    for (Bundle.BundleEntryComponent entry : bundle.getEntry()) {
      if (entry.getResource() instanceof org.hl7.fhir.r4.model.Coverage fhirCoverage) {
        coverages.add(coverageMapper.toDomain(fhirCoverage, memberId));
      }
    }
    // Primary first (FR-026). Sorted here rather than trusting server order, which FHIR does not
    // guarantee.
    return coverages.stream().sorted(Comparator.comparingInt(Coverage::precedence)).toList();
  }

  /**
   * Benefit terms and accumulators for one service under one coverage (T119).
   *
   * <p>Retrieval only — every judgement about what the data means lives in {@link
   * com.example.eligibility.fhir.mapping.BenefitMapper}, so the fixture-backed adapter and this one
   * cannot interpret the same response differently.
   *
   * <p>{@code asOfDate} deliberately does not filter the search. Restricting the query to responses
   * dated on or before the service date would hide the current response for a future service date, and
   * a payer's response carries its own {@code benefitPeriod} that the mapper matches against — so
   * plan-year selection happens on data we have rather than by excluding data we might need (FR-027).
   */
  @Override
  public BenefitLookupResult findBenefitDetail(
      MemberId memberId, CoverageId coverageId, Service service, LocalDate asOfDate) {

    Bundle bundle =
        executeSearch(
            client
                .search()
                .forResource(org.hl7.fhir.r4.model.CoverageEligibilityResponse.class)
                .where(
                    new TokenClientParam("patient.identifier")
                        .exactly()
                        .systemAndCode(memberIdSystem, memberId.value()))
                .returnBundle(Bundle.class));

    for (Bundle.BundleEntryComponent entry : bundle.getEntry()) {
      if (entry.getResource() instanceof org.hl7.fhir.r4.model.CoverageEligibilityResponse response) {
        BenefitLookupResult result = benefitMapper.toDomain(response, coverageId, service);
        // Skip responses that say nothing about this coverage or service rather than returning on the
        // first entry: a patient legitimately has one response per plan year, and stopping at an
        // unrelated one would report "no benefit information" while the answer sat in the next entry.
        if (result.kind() != BenefitLookupResult.Kind.UNAVAILABLE) {
          return result;
        }
      }
    }

    // Nothing in the bundle addressed this service. An absence of information, not a refusal — the
    // caller keeps those distinct (FR-025).
    return BenefitLookupResult.unavailable();
  }

  /** Source references for everything retrieved, so a determination can cite them (SC-007). */
  public Set<SourceRecordRef> referencesFor(List<Patient> patients, List<org.hl7.fhir.r4.model.Coverage> coverages) {
    Instant now = Instant.now();
    Set<SourceRecordRef> refs = new LinkedHashSet<>();
    patients.forEach(p -> refs.add(patientMapper.reference(p, now)));
    coverages.forEach(c -> refs.add(coverageMapper.reference(c, now)));
    return refs;
  }

  private ca.uhn.fhir.rest.gclient.IQuery<Bundle> buildMemberQuery(MemberSearch search) {
    var query = client.search().forResource(Patient.class);

    if (search.memberId().isPresent()) {
      return query
          .where(
              new TokenClientParam("identifier")
                  .exactly()
                  .systemAndCode(memberIdSystem, search.memberId().get().value()))
          .returnBundle(Bundle.class);
    }

    // Name plus birth date. Both are required by the sufficiency rule, so no broad scan is possible.
    var byName =
        query
            .where(Patient.FAMILY.matches().value(search.name().orElseThrow().family()))
            .and(Patient.BIRTHDATE.exactly().day(search.birthDate().orElseThrow().toString()));

    return byName.count(maxCandidates).returnBundle(Bundle.class);
  }

  /**
   * Run a search, translating transport failures into {@link SourceUnavailableException}.
   *
   * <p>The catch list is the point. A 404 or an empty bundle is a legitimate "nothing found"; a
   * timeout, connection refusal, or 5xx is "we do not know" — and those must not collapse into each
   * other (FR-036). Retries are bounded by the HAPI client configuration (FR-037); nothing here loops.
   */
  private Bundle executeSearch(ca.uhn.fhir.rest.gclient.IQuery<Bundle> query) {
    try {
      return query.execute();
    } catch (ca.uhn.fhir.rest.server.exceptions.ResourceNotFoundException e) {
      // Genuinely nothing there. An empty bundle is the correct answer, not a failure.
      return new Bundle();
    } catch (ca.uhn.fhir.rest.client.exceptions.FhirClientConnectionException e) {
      boolean timedOut = e.getCause() instanceof java.net.SocketTimeoutException;
      throw new SourceUnavailableException("eligibility repository unreachable", timedOut, e);
    } catch (ca.uhn.fhir.rest.server.exceptions.BaseServerResponseException e) {
      throw new SourceUnavailableException("eligibility repository returned " + e.getStatusCode(), false, e);
    }
  }
}
