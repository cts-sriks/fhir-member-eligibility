package com.example.eligibility.domain;

import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.DeterminationOutcome;
import com.example.eligibility.domain.model.EligibilityDetermination;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.SourceRecordRef;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Decides eligibility. <strong>The single determination path both modes call.</strong>
 *
 * <p>This is what makes FR-003 structural rather than a hope. Query Mode and Agent Mode do not each
 * decide coverage and then get compared by a test — they call this class, so a divergence between
 * them is not merely a defect, it is impossible without adding a second implementation. The agent's
 * job is to work out <em>what to ask</em>; the answer comes from here.
 *
 * <p>Deliberately free of Spring, HAPI, and the Anthropic SDK, enforced by {@code
 * DomainPurityArchTest}. The whole FR-004 truth table is therefore exercisable with plain objects in
 * milliseconds — which matters, because it is the most consequential logic in the feature.
 */
public class DeterminationEngine {

  /**
   * Resolve candidates and coverages into one outcome.
   *
   * <p>The order of the branches below is the requirement, not a style choice. "No member matched"
   * must be decided before anything looks at coverage, because an empty coverage list means two
   * completely different things depending on whether the member exists — and reporting a no-match as
   * "not covered" tells a covered member they have no coverage.
   *
   * @param candidates members matching the search, in the order the repository returned them
   * @param coverages coverages for the single matched member; ignored when the match is not unique
   * @param evaluatedDate the absolute date coverage is evaluated against
   * @param coverageAsOf as-of time of the underlying data (FR-005)
   */
  public EligibilityDetermination determine(
      List<Member> candidates,
      List<Coverage> coverages,
      LocalDate evaluatedDate,
      Instant coverageAsOf,
      Set<SourceRecordRef> references) {

    Objects.requireNonNull(candidates, "candidates");
    Objects.requireNonNull(coverages, "coverages");
    Objects.requireNonNull(evaluatedDate, "evaluatedDate");
    Objects.requireNonNull(coverageAsOf, "coverageAsOf");
    Objects.requireNonNull(references, "references");

    // 1. Nobody matched. Emphatically not "not covered" — there is no member to be uncovered.
    if (candidates.isEmpty()) {
      return build(DeterminationOutcome.NO_MEMBER_MATCH, evaluatedDate, coverageAsOf, List.of(), List.of(), Set.of());
    }

    // 2. Ambiguous. Withhold everything until a human picks (FR-009); guessing here would attribute
    //    one person's coverage to another.
    if (candidates.size() > 1) {
      return build(
          DeterminationOutcome.MULTIPLE_MEMBER_MATCH,
          evaluatedDate,
          coverageAsOf,
          candidates,
          List.of(),
          references);
    }

    List<Member> theMember = List.of(candidates.get(0));

    // 3. The member exists but has nothing on file. Distinct from an expired policy: one means "we
    //    have no record of coverage", the other "we have a record and it does not cover this date".
    if (coverages.isEmpty()) {
      return build(
          DeterminationOutcome.NO_COVERAGE_ON_RECORD, evaluatedDate, coverageAsOf, theMember, List.of(), references);
    }

    List<Coverage> byPrecedence =
        coverages.stream().sorted(Comparator.comparingInt(Coverage::precedence)).toList();

    // 4. Active if ANY coverage is in force. A member with a lapsed primary and an active secondary is
    //    covered, and reporting otherwise on the primary alone would be wrong (FR-026).
    List<Coverage> active = byPrecedence.stream().filter(c -> c.isActiveOn(evaluatedDate)).toList();

    if (!active.isEmpty()) {
      return build(DeterminationOutcome.COVERAGE_ACTIVE, evaluatedDate, coverageAsOf, theMember, active, references);
    }

    // 5. Coverage exists but not for this date. The records are returned anyway so the representative
    //    can say *why* — an inactive answer that hides the period leaves them unable to explain it.
    return build(
        DeterminationOutcome.COVERAGE_INACTIVE, evaluatedDate, coverageAsOf, theMember, byPrecedence, references);
  }

  /**
   * Attach benefit detail to a determination (FR-021, US4).
   *
   * <p>Layered on top of {@link #determine} rather than folded into it, because benefit detail is
   * meaningless unless coverage is already established: quoting a copay for a member whose policy
   * lapsed would answer a question nobody asked and imply one that is false.
   *
   * <p>The three lookup outcomes stay distinct all the way through, because collapsing the last two
   * misinforms the member (FR-025):
   *
   * <ul>
   *   <li>{@code FOUND} — terms and accumulators attach.
   *   <li>{@code NOT_COVERED} — the plan excludes the service. A definite answer, so the exclusion
   *       attaches as a benefit carrying {@code CoveredStatus.NOT_COVERED}.
   *   <li>{@code UNAVAILABLE} — no benefit line exists. Nothing attaches; the coverage determination
   *       stands on its own and the representative is told the detail is unavailable, not that the
   *       plan said no.
   * </ul>
   *
   * <p>Accumulators are filtered to the plan year containing the evaluated date. Balances do not carry
   * forward across a plan-year boundary (FR-027), and showing this year's remaining deductible against
   * next year's service date would understate what the member owes.
   */
  public EligibilityDetermination withBenefit(
      EligibilityDetermination base, BenefitLookupResult lookup, LocalDate evaluatedDate) {

    Objects.requireNonNull(base, "base");
    Objects.requireNonNull(lookup, "lookup");
    Objects.requireNonNull(evaluatedDate, "evaluatedDate");

    // Benefit detail only makes sense on top of active coverage. Attaching it to an inactive or
    // absent policy would present cost figures for care the plan will not pay for at all.
    if (base.outcome() != DeterminationOutcome.COVERAGE_ACTIVE
        || lookup.kind() == BenefitLookupResult.Kind.UNAVAILABLE) {
      return base;
    }

    List<com.example.eligibility.domain.model.Benefit> benefits =
        lookup.benefit().map(List::of).orElseGet(List::of);

    List<com.example.eligibility.domain.model.Accumulator> applicable =
        lookup.accumulators().stream().filter(a -> a.appliesTo(evaluatedDate)).toList();

    Set<SourceRecordRef> combined = new LinkedHashSet<>(base.references());
    combined.addAll(lookup.references());

    return new EligibilityDetermination(
        base.outcome(),
        base.evaluatedDate(),
        base.coverageAsOf(),
        base.matchedMembers(),
        base.coverages(),
        benefits,
        applicable,
        combined,
        base.narrative(),
        base.unavailableReason());
  }

  /**
   * An abstention: the data could not support an answer (FR-013).
   *
   * <p>Distinct from every outcome above, all of which are answers. Separated into its own factory so
   * a caller cannot produce one by accident — an abstention should be a decision, not a fallthrough.
   */
  public EligibilityDetermination indeterminate(
      LocalDate evaluatedDate, Instant coverageAsOf, String reasonMissing, Set<SourceRecordRef> references) {
    if (reasonMissing == null || reasonMissing.isBlank()) {
      throw new IllegalArgumentException("an abstention must state what is missing");
    }
    return new EligibilityDetermination(
        DeterminationOutcome.INDETERMINATE,
        evaluatedDate,
        coverageAsOf,
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        Set.copyOf(references),
        Optional.empty(),
        Optional.of(reasonMissing));
  }

  private static EligibilityDetermination build(
      DeterminationOutcome outcome,
      LocalDate evaluatedDate,
      Instant coverageAsOf,
      List<Member> members,
      List<Coverage> coverages,
      Set<SourceRecordRef> references) {
    return new EligibilityDetermination(
        outcome,
        evaluatedDate,
        coverageAsOf,
        members,
        coverages,
        List.of(),
        List.of(),
        new LinkedHashSet<>(references),
        Optional.empty(),
        Optional.empty());
  }
}
