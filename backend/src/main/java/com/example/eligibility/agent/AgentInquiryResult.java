package com.example.eligibility.agent;

import com.example.eligibility.audit.trace.TraceStep;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.TerminalStatus;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The outcome of one Agent Mode inquiry.
 *
 * <p>Carries the trace as a first-class field rather than writing it away as a side effect, because
 * everything the agent did has to be reconstructable without re-running it (Principle II, US3). A loop
 * that logged its steps and returned only an answer would make the audit trail depend on log retention.
 *
 * @param status how the inquiry ended. {@code COMPLETED} and {@code ABSTAINED} are both successful
 *     outcomes — an abstention is an answer, and conflating it with {@code FAILED} would hide the
 *     feature's most important safety behaviour behind an error rate (FR-013)
 * @param answer the narrative shown to the representative. Absent for {@code REFUSED} and for failures,
 *     where a partial answer would be worse than none
 * @param references every source record any tool touched, folded together for the audit write (SC-007)
 * @param trace per-turn model calls and tool invocations, in order
 * @param refusalCategory present only when {@code status == REFUSED}, from the API's stop details
 */
public record AgentInquiryResult(
    TerminalStatus status,
    Optional<String> answer,
    Set<SourceRecordRef> references,
    List<TraceStep> trace,
    Optional<String> refusalCategory) {

  public AgentInquiryResult {
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(answer, "answer");
    Objects.requireNonNull(refusalCategory, "refusalCategory");
    references = Set.copyOf(Objects.requireNonNullElse(references, Set.<SourceRecordRef>of()));
    trace = List.copyOf(Objects.requireNonNullElse(trace, List.<TraceStep>of()));

    // A refusal that does not say it was refused is indistinguishable from a normal empty answer, and
    // the representative would retry it forever.
    if (status == TerminalStatus.REFUSED && refusalCategory.isEmpty()) {
      throw new IllegalArgumentException("a REFUSED inquiry must record the refusal category");
    }
    if (status == TerminalStatus.COMPLETED && answer.isEmpty()) {
      throw new IllegalArgumentException("a COMPLETED inquiry must carry an answer");
    }
  }

  /** Total tokens across every model call, for the audit record and the budget report. */
  public long totalTokens() {
    return trace.stream()
        .filter(TraceStep.ModelCall.class::isInstance)
        .map(TraceStep.ModelCall.class::cast)
        .mapToLong(call -> call.usage().total())
        .sum();
  }

  /**
   * Whether any turn read from the prompt cache.
   *
   * <p>Used by {@code PromptCacheIntegrationTest} (T072). Zero cache reads across repeated
   * identical-prefix inquiries means a silent invalidator has crept into the prefix — a timestamp in the
   * system prompt, a reordered tool list — and the only symptom is the bill.
   */
  public long cacheReadTokens() {
    return trace.stream()
        .filter(TraceStep.ModelCall.class::isInstance)
        .map(TraceStep.ModelCall.class::cast)
        .mapToLong(call -> call.usage().cacheReadInputTokens())
        .sum();
  }
}
