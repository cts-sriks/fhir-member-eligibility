package com.example.eligibility.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The outcome of an eligibility inquiry.
 *
 * <p>The invariants below are enforced in the constructor rather than checked by tests, because the
 * failures they prevent are not crashes — they are a representative confidently telling a member
 * something false. An unconstructible bad state cannot reach a screen.
 *
 * <h2>On citations</h2>
 *
 * <p>data-model.md states flatly that {@code references} must be non-empty, so that SC-007 (zero
 * determinations unsupported by a cited record) holds structurally. Implementing it revealed that the
 * rule cannot apply uniformly: a {@link DeterminationOutcome#NO_MEMBER_MATCH} has <em>nothing to
 * cite</em>, because the search returned no records. Requiring a citation there would force a
 * fabricated one, which is the opposite of the intent.
 *
 * <p>The rule is therefore scoped to outcomes that <em>assert something about a member's coverage</em>:
 *
 * <table border="1">
 *   <caption>Citation requirement by outcome</caption>
 *   <tr><th>Outcome</th><th>Citation required</th><th>Why</th></tr>
 *   <tr><td>{@code NO_MEMBER_MATCH}</td><td>No</td><td>Nothing was found; there is no record to cite</td></tr>
 *   <tr><td>{@code INDETERMINATE}</td><td>No</td><td>An abstention asserts nothing, but must say what is missing</td></tr>
 *   <tr><td>{@code MULTIPLE_MEMBER_MATCH}</td><td>Yes</td><td>Cites the candidate records offered for selection</td></tr>
 *   <tr><td>{@code NO_COVERAGE_ON_RECORD}</td><td>Yes</td><td>Asserts the member exists — cite the member record</td></tr>
 *   <tr><td>{@code COVERAGE_ACTIVE} / {@code COVERAGE_INACTIVE}</td><td>Yes</td><td>Asserts coverage state</td></tr>
 * </table>
 */
public record EligibilityDetermination(
    DeterminationOutcome outcome,
    LocalDate evaluatedDate,
    Instant coverageAsOf,
    List<Member> matchedMembers,
    List<Coverage> coverages,
    List<Benefit> benefits,
    List<Accumulator> accumulators,
    Set<SourceRecordRef> references,
    Optional<String> narrative,
    Optional<String> unavailableReason) {

  public EligibilityDetermination {
    Objects.requireNonNull(outcome, "outcome");
    Objects.requireNonNull(evaluatedDate, "evaluatedDate");
    Objects.requireNonNull(coverageAsOf, "coverageAsOf");
    Objects.requireNonNull(narrative, "narrative");
    Objects.requireNonNull(unavailableReason, "unavailableReason");

    matchedMembers = List.copyOf(Objects.requireNonNullElse(matchedMembers, List.<Member>of()));
    coverages = List.copyOf(Objects.requireNonNullElse(coverages, List.<Coverage>of()));
    benefits = List.copyOf(Objects.requireNonNullElse(benefits, List.<Benefit>of()));
    accumulators = List.copyOf(Objects.requireNonNullElse(accumulators, List.<Accumulator>of()));
    references = Set.copyOf(Objects.requireNonNullElse(references, Set.<SourceRecordRef>of()));

    if (requiresCitation(outcome) && references.isEmpty()) {
      throw new IllegalArgumentException(
          "outcome " + outcome + " asserts something about a member and must cite its supporting records");
    }

    // An abstention that does not say what is missing is indistinguishable from a shrug (FR-013).
    if (outcome == DeterminationOutcome.INDETERMINATE && unavailableReason.isEmpty()) {
      throw new IllegalArgumentException("INDETERMINATE requires a stated reason naming what is missing");
    }

    if (outcome == DeterminationOutcome.NO_MEMBER_MATCH && !matchedMembers.isEmpty()) {
      throw new IllegalArgumentException("NO_MEMBER_MATCH cannot carry matched members");
    }

    if (outcome == DeterminationOutcome.MULTIPLE_MEMBER_MATCH) {
      if (matchedMembers.size() < 2) {
        throw new IllegalArgumentException("MULTIPLE_MEMBER_MATCH requires at least two candidates");
      }
      // Disclosure is withheld until the representative selects one (FR-009). Enforced here rather
      // than in the controller so no future caller can construct the leaking shape at all.
      if (!coverages.isEmpty() || !benefits.isEmpty() || !accumulators.isEmpty()) {
        throw new IllegalArgumentException(
            "MULTIPLE_MEMBER_MATCH must not disclose coverage or benefit detail before a member is selected");
      }
    }

    if (assertsCoverageState(outcome) && matchedMembers.size() != 1) {
      throw new IllegalArgumentException(outcome + " applies to exactly one member");
    }

    if (outcome == DeterminationOutcome.NO_COVERAGE_ON_RECORD && !coverages.isEmpty()) {
      throw new IllegalArgumentException("NO_COVERAGE_ON_RECORD cannot carry coverages");
    }

    if (outcome == DeterminationOutcome.COVERAGE_ACTIVE && coverages.isEmpty()) {
      throw new IllegalArgumentException("COVERAGE_ACTIVE requires the coverage that is active");
    }
  }

  private static boolean requiresCitation(DeterminationOutcome outcome) {
    return outcome != DeterminationOutcome.NO_MEMBER_MATCH && outcome != DeterminationOutcome.INDETERMINATE;
  }

  private static boolean assertsCoverageState(DeterminationOutcome outcome) {
    return outcome == DeterminationOutcome.COVERAGE_ACTIVE
        || outcome == DeterminationOutcome.COVERAGE_INACTIVE
        || outcome == DeterminationOutcome.NO_COVERAGE_ON_RECORD;
  }

  /** The coverage that decided the outcome — the primary, when several are in force (FR-026). */
  public Optional<Coverage> decidingCoverage() {
    return coverages.stream().min((a, b) -> Integer.compare(a.precedence(), b.precedence()));
  }
}
