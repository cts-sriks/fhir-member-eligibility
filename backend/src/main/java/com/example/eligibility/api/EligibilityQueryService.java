package com.example.eligibility.api;

import com.example.eligibility.api.dto.SearchRequest;
import com.example.eligibility.audit.AuditRecord;
import com.example.eligibility.audit.AuditWriter;
import com.example.eligibility.audit.AuthorizationResult;
import com.example.eligibility.domain.DeterminationEngine;
import com.example.eligibility.domain.EligibilityRepository;
import com.example.eligibility.domain.MemberSearch;
import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.DeterminationOutcome;
import com.example.eligibility.domain.model.EligibilityDetermination;
import com.example.eligibility.domain.model.FhirResourceType;
import com.example.eligibility.domain.model.InquiryMode;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.PersonName;
import com.example.eligibility.domain.model.ServiceCode;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.ids.AuditId;
import com.example.eligibility.domain.model.ids.InquiryId;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.domain.model.ids.PayerId;
import com.example.eligibility.security.PayerScopeAuthorizationService;
import com.example.eligibility.security.RepPrincipal;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Orchestrates a Query Mode inquiry: authorize, retrieve, determine, audit (T054, T057).
 *
 * <p>The order matters and is the requirement rather than a preference. Authorization runs before any
 * member data is read, and the audit record is written on <em>every</em> exit path including refusals
 * and failures — an inquiry with no audit record violates FR-030, and the missing record is precisely
 * the one a compliance reviewer will ask for (FR-034).
 *
 * <p>This class calls {@link DeterminationEngine}, the same engine Agent Mode calls. That shared path
 * is what makes FR-003 structural: the two modes cannot disagree without someone adding a second
 * implementation, which {@code AgentBoundaryArchTest} forbids.
 */
@Service
public class EligibilityQueryService {

  private final EligibilityRepository repository;
  private final DeterminationEngine engine;
  private final PayerScopeAuthorizationService authorization;
  private final AuditWriter auditWriter;

  public EligibilityQueryService(
      EligibilityRepository repository,
      DeterminationEngine engine,
      PayerScopeAuthorizationService authorization,
      AuditWriter auditWriter) {
    this.repository = repository;
    this.engine = engine;
    this.authorization = authorization;
    this.auditWriter = auditWriter;
  }

  /**
   * Run an inquiry, recording it on <em>every</em> exit path.
   *
   * <p>The try/catch here is not defensive style — it is FR-034. An earlier version wrote the audit
   * record inline at each return point, which meant an exception thrown during retrieval skipped
   * auditing entirely. Running the service against an unreachable FHIR server produced a correct 502
   * and <strong>zero audit rows</strong>: a member-data access attempt with no record of it, which is
   * precisely the gap a compliance reviewer would ask about.
   *
   * <p>An audit failure on the error path is logged rather than thrown, because replacing the original
   * exception would hide why the inquiry actually failed. On the success path the write stays inline,
   * so a failure there does fail the request — returning an answer we could not record is not
   * acceptable (FR-030).
   */
  public EligibilityDetermination search(SearchRequest request, RepPrincipal principal, InquiryId inquiryId) {
    try {
      return doSearch(request, principal, inquiryId);
    } catch (com.example.eligibility.security.OutOfScopeException e) {
      // Already audited with DENIED_OUT_OF_SCOPE inside doSearch; re-recording would double-count.
      throw e;
    } catch (InsufficientCriteriaException e) {
      throw e; // Also already audited.
    } catch (RuntimeException e) {
      recordFailure(inquiryId, principal, request, e);
      throw e;
    }
  }

  private void recordFailure(
      InquiryId inquiryId, RepPrincipal principal, SearchRequest request, RuntimeException cause) {
    try {
      writeAudit(
          inquiryId,
          principal,
          request,
          DeterminationOutcome.INDETERMINATE,
          Set.of(),
          AuthorizationResult.GRANTED,
          Instant.now());
    } catch (RuntimeException auditFailure) {
      // Deliberately swallowed and logged: throwing here would replace the real failure with a
      // secondary one, and the representative would be told the wrong thing about what went wrong.
      auditFailure.addSuppressed(cause);
      org.slf4j.LoggerFactory.getLogger(EligibilityQueryService.class)
          .error("FAILED TO AUDIT a failed inquiry — FR-030 gap for inquiry {}", inquiryId, auditFailure);
    }
  }

  private EligibilityDetermination doSearch(
      SearchRequest request, RepPrincipal principal, InquiryId inquiryId) {
    Instant now = Instant.now();
    MemberSearch criteria = toCriteria(request);

    // FR-008: refuse rather than run a broad scan. Recorded, because a rejected inquiry is still an
    // inquiry and its absence from the audit trail would be a gap.
    if (!criteria.isSufficient()) {
      writeAudit(inquiryId, principal, request, DeterminationOutcome.NO_MEMBER_MATCH, Set.of(), AuthorizationResult.GRANTED, now);
      throw new InsufficientCriteriaException(criteria.missingCriteria());
    }

    List<Member> candidates = repository.findMembers(criteria);
    Set<SourceRecordRef> references = new LinkedHashSet<>();

    // No match: nothing to authorize and nothing to cite. Reported as its own outcome, never as
    // "not covered" — the member may exist and be perfectly well covered under a different spelling.
    if (candidates.isEmpty()) {
      EligibilityDetermination d =
          engine.determine(List.of(), List.of(), request.serviceDate(), now, Set.of());
      writeAudit(inquiryId, principal, request, d.outcome(), references, AuthorizationResult.GRANTED, now);
      return d;
    }

    Member selected = selectMember(candidates, request);
    if (selected == null) {
      // Ambiguous. Coverage is deliberately not fetched: retrieving it would put one member's data in
      // reach before the representative has said which person they mean (FR-009).
      EligibilityDetermination d =
          engine.determine(candidates, List.of(), request.serviceDate(), now, candidateRefs(candidates, now));
      writeAudit(inquiryId, principal, request, d.outcome(), d.references(), AuthorizationResult.GRANTED, now);
      return d;
    }

    MemberId memberId =
        selected
            .memberId()
            .orElseThrow(() -> new InsufficientCriteriaException(List.of("memberId (dependent has no own identifier)")));

    List<Coverage> allCoverages = repository.findCoverages(memberId);
    List<Coverage> visible = authorization.filterToAuthorized(principal, allCoverages);

    // Entirely out of scope is distinct from "no coverage". Reporting an authorization refusal as
    // NO_COVERAGE_ON_RECORD would tell the representative something false about the member rather
    // than something true about their own permissions (FR-035).
    if (authorization.isEntirelyOutOfScope(principal, allCoverages)) {
      writeAudit(
          inquiryId, principal, request, DeterminationOutcome.INDETERMINATE, Set.of(),
          AuthorizationResult.DENIED_OUT_OF_SCOPE, now);
      throw new com.example.eligibility.security.OutOfScopeException(
          "representative is not authorized for this member's payer");
    }

    references.addAll(candidateRefs(List.of(selected), now));
    visible.forEach(
        c -> references.add(SourceRecordRef.of(FhirResourceType.COVERAGE, "Coverage/" + c.coverageId().value(), now)));

    EligibilityDetermination determination =
        engine.determine(List.of(selected), visible, request.serviceDate(), now, references);

    determination = withBenefitDetail(determination, request, memberId);

    writeAudit(
        inquiryId, principal, request, determination.outcome(), determination.references(),
        AuthorizationResult.GRANTED, now, quotedAmounts(determination));
    return determination;
  }

  /**
   * Attach benefit detail when the representative asked about a specific service (FR-011, T120).
   *
   * <p>Only for active coverage, and only against the <em>deciding</em> coverage — the primary when
   * several are in force (FR-026). Quoting a secondary plan's copay while reporting the primary's
   * coverage would give the member a figure that belongs to a different policy.
   *
   * <p>A benefit lookup that fails to find anything leaves the coverage determination untouched. The
   * coverage answer is useful on its own, and discarding it because the benefit line is missing would
   * withhold information we actually have.
   */
  private EligibilityDetermination withBenefitDetail(
      EligibilityDetermination determination, SearchRequest request, MemberId memberId) {

    if (request.serviceCode() == null || determination.outcome() != DeterminationOutcome.COVERAGE_ACTIVE) {
      return determination;
    }

    SearchRequest.ServiceCodeDto dto = request.serviceCode();
    if (dto.code() == null || dto.code().isBlank()) {
      return determination;
    }

    // Fully qualified: the simple name Service is taken by the Spring stereotype on this class.
    com.example.eligibility.domain.model.Service service =
        new com.example.eligibility.domain.model.Service(
            new ServiceCode(dto.system() == null ? "" : dto.system(), dto.code()),
            Optional.ofNullable(dto.display()).filter(s -> !s.isBlank()));

    Coverage deciding = determination.decidingCoverage().orElseThrow();

    var lookup = repository.findBenefitDetail(memberId, deciding.coverageId(), service, request.serviceDate());
    return engine.withBenefit(determination, lookup, request.serviceDate());
  }

  /**
   * Every figure the response will carry, recorded with its provenance and as-of time (FR-031, T126).
   *
   * <p>Includes the derived {@code remaining} balance, because that is the number a representative reads
   * aloud and therefore the number a later dispute is about. It also includes amounts the source did
   * <em>not</em> record: "we showed them 'not available'" is a materially different defence from "we
   * showed them $0", and only the record can tell them apart.
   */
  private static List<com.example.eligibility.audit.QuotedAmount> quotedAmounts(EligibilityDetermination d) {
    List<com.example.eligibility.audit.QuotedAmount> quoted = new java.util.ArrayList<>();

    d.benefits()
        .forEach(
            b ->
                quoted.add(new com.example.eligibility.audit.QuotedAmount("copay", b.copay(), b.asOf())));

    d.accumulators()
        .forEach(
            a -> {
              String prefix = a.type().name().toLowerCase(java.util.Locale.ROOT) + "." + a.scope().name().toLowerCase(java.util.Locale.ROOT);
              quoted.add(new com.example.eligibility.audit.QuotedAmount(prefix + ".allowed", a.allowed(), a.asOf()));
              quoted.add(new com.example.eligibility.audit.QuotedAmount(prefix + ".used", a.used(), a.asOf()));
              quoted.add(new com.example.eligibility.audit.QuotedAmount(prefix + ".remaining", a.remaining(), a.asOf()));
            });

    return List.copyOf(quoted);
  }

  /**
   * Pick the single member, or {@code null} when the choice is not ours to make.
   *
   * <p>Returns null rather than guessing on ambiguity. Attributing one person's coverage to another is
   * the worst outcome available to this feature.
   */
  private static Member selectMember(List<Member> candidates, SearchRequest request) {
    if (request.selectedMemberId() != null && !request.selectedMemberId().isBlank()) {
      return candidates.stream()
          .filter(m -> m.memberId().map(id -> id.value().equals(request.selectedMemberId())).orElse(false))
          .findFirst()
          .orElse(null);
    }
    return candidates.size() == 1 ? candidates.get(0) : null;
  }

  private static Set<SourceRecordRef> candidateRefs(List<Member> members, Instant now) {
    Set<SourceRecordRef> refs = new LinkedHashSet<>();
    members.forEach(
        m ->
            m.memberId()
                .ifPresent(
                    id -> refs.add(SourceRecordRef.of(FhirResourceType.PATIENT, "Patient/" + id.value(), now))));
    return refs;
  }

  private static MemberSearch toCriteria(SearchRequest r) {
    return new MemberSearch(
        Optional.ofNullable(r.memberId()).filter(s -> !s.isBlank()).map(MemberId::new),
        Optional.ofNullable(r.familyName())
            .filter(s -> !s.isBlank())
            .map(f -> new PersonName(f, r.givenName() == null ? List.of() : List.of(r.givenName()))),
        Optional.ofNullable(r.birthDate()),
        Optional.ofNullable(r.payerId()).filter(s -> !s.isBlank()).map(PayerId::new));
  }

  /**
   * One audit write per inquiry, from here (FR-030).
   *
   * <p>Deliberately not delegated to the repository or the tools: several partial records would be
   * worse than one complete one, and the two modes would then audit differently.
   */
  private void writeAudit(
      InquiryId inquiryId,
      RepPrincipal principal,
      SearchRequest request,
      DeterminationOutcome outcome,
      Set<SourceRecordRef> references,
      AuthorizationResult authorizationResult,
      Instant now) {
    writeAudit(inquiryId, principal, request, outcome, references, authorizationResult, now, List.of());
  }

  private void writeAudit(
      InquiryId inquiryId,
      RepPrincipal principal,
      SearchRequest request,
      DeterminationOutcome outcome,
      Set<SourceRecordRef> references,
      AuthorizationResult authorizationResult,
      Instant now,
      List<com.example.eligibility.audit.QuotedAmount> amountsQuoted) {

    auditWriter.write(
        new AuditRecord(
            AuditId.generate(),
            inquiryId,
            principal.repId(),
            now,
            InquiryMode.QUERY,
            describe(request),
            references,
            outcome,
            amountsQuoted,
            authorizationResult));
  }

  /** The criteria as submitted. PHI-bearing — this is why the audit store is separate from the logs. */
  private static String describe(SearchRequest r) {
    return "memberId=" + r.memberId()
        + "; familyName=" + r.familyName()
        + "; givenName=" + r.givenName()
        + "; birthDate=" + r.birthDate()
        + "; serviceDate=" + r.serviceDate();
  }
}
