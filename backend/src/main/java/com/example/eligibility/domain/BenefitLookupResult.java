package com.example.eligibility.domain;

import com.example.eligibility.domain.model.Accumulator;
import com.example.eligibility.domain.model.Benefit;
import com.example.eligibility.domain.model.SourceRecordRef;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The outcome of a benefit lookup.
 *
 * <p>Three states, and conflating the last two misinforms the member (FR-025):
 *
 * <ul>
 *   <li>{@link Kind#FOUND} — terms and accumulators were retrieved.
 *   <li>{@link Kind#NOT_COVERED} — the plan excludes this service. A definite answer.
 *   <li>{@link Kind#UNAVAILABLE} — no benefit line exists. An absence of information, which is not
 *       the same as a "no" and must not be presented as one.
 * </ul>
 */
public record BenefitLookupResult(
    Kind kind, Optional<Benefit> benefit, List<Accumulator> accumulators, Set<SourceRecordRef> references) {

  public enum Kind {
    FOUND,
    NOT_COVERED,
    UNAVAILABLE
  }

  public BenefitLookupResult {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(benefit, "benefit");
    accumulators = List.copyOf(Objects.requireNonNullElse(accumulators, List.<Accumulator>of()));
    references = Set.copyOf(Objects.requireNonNullElse(references, Set.<SourceRecordRef>of()));

    if (kind == Kind.FOUND && benefit.isEmpty()) {
      throw new IllegalArgumentException("a FOUND result must carry benefit terms");
    }
    // A cited-record set is what makes SC-007 structural; a FOUND result with nothing behind it would
    // be an uncitable claim about money.
    if (kind == Kind.FOUND && references.isEmpty()) {
      throw new IllegalArgumentException("a FOUND result must cite at least one source record");
    }
  }

  public static BenefitLookupResult found(
      Benefit benefit, List<Accumulator> accumulators, Set<SourceRecordRef> references) {
    return new BenefitLookupResult(Kind.FOUND, Optional.of(benefit), accumulators, references);
  }

  /** The plan explicitly excludes this service. */
  public static BenefitLookupResult notCovered(Benefit exclusion, Set<SourceRecordRef> references) {
    return new BenefitLookupResult(Kind.NOT_COVERED, Optional.of(exclusion), List.of(), references);
  }

  /** No benefit line exists for the service. Distinct from the plan saying no. */
  public static BenefitLookupResult unavailable() {
    return new BenefitLookupResult(Kind.UNAVAILABLE, Optional.empty(), List.of(), Set.of());
  }
}
