package com.example.eligibility.domain;

import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.Service;
import com.example.eligibility.domain.model.ids.CoverageId;
import com.example.eligibility.domain.model.ids.MemberId;
import java.time.LocalDate;
import java.util.List;

/**
 * The port through which the determination engine reaches the source of record.
 *
 * <p>Domain-typed throughout: no FHIR type appears in any signature. That inversion is the whole
 * point — it lets {@code DeterminationEngine} be unit-tested against plain objects with no container
 * and no server, and it keeps FHIR's pervasive optionality from leaking into determination logic as
 * defensive null checks. An ArchUnit rule enforces that {@code domain} never imports
 * {@code org.hl7.fhir}.
 *
 * <p><strong>Read-only by construction.</strong> There is no create, update, or delete method here,
 * and the HAPI client behind the adapter is built without write capability. FR-018 therefore holds
 * because no write path exists, not because one is guarded.
 */
public interface EligibilityRepository {

  /**
   * Find members matching identifying criteria.
   *
   * <p>Returns zero, one, or several. The caller distinguishes those cases; this method never picks a
   * winner, because choosing among candidate members is a decision for a human (FR-009, FR-016).
   */
  List<Member> findMembers(MemberSearch search);

  /**
   * All coverages recorded for a member, ordered by precedence with the primary first (FR-026).
   *
   * <p>An empty list means the member has no coverage on record — which is a different outcome from
   * the member not existing, and from coverage existing but being inactive.
   */
  List<Coverage> findCoverages(MemberId memberId);

  /**
   * Benefit terms and accumulators for one service under one coverage.
   *
   * <p>Returns {@link BenefitLookupResult#notCovered()} when the plan excludes the service, and
   * {@link BenefitLookupResult#unavailable()} when no benefit line exists for it. Those are different
   * answers (FR-025) and collapsing them misinforms the member.
   */
  BenefitLookupResult findBenefitDetail(MemberId memberId, CoverageId coverageId, Service service, LocalDate asOfDate);
}
