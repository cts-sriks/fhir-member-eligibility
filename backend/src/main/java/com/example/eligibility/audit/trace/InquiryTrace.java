package com.example.eligibility.audit.trace;

import com.example.eligibility.domain.model.TerminalStatus;
import com.example.eligibility.domain.model.ids.InquiryId;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * The recorded execution of one inquiry (FR-033, Principle II).
 *
 * <p>The point of this object is that a bad answer must be diagnosable <em>without re-running the
 * inquiry</em>. Non-deterministic systems cannot be debugged by reading source code, so the trace is
 * a deliverable rather than a by-product.
 *
 * <p>PHI-free by construction — every step carries redacted summaries. The member data for the same
 * inquiry lives in the audit record.
 */
public record InquiryTrace(
    InquiryId inquiryId,
    Instant startedAt,
    Duration elapsed,
    List<TraceStep> steps,
    TokenUsage tokenUsage,
    TerminalStatus terminalStatus) {

  public InquiryTrace {
    Objects.requireNonNull(inquiryId, "inquiryId");
    Objects.requireNonNull(startedAt, "startedAt");
    Objects.requireNonNull(elapsed, "elapsed");
    Objects.requireNonNull(tokenUsage, "tokenUsage");
    Objects.requireNonNull(terminalStatus, "terminalStatus");
    steps = List.copyOf(Objects.requireNonNullElse(steps, List.<TraceStep>of()));
    if (elapsed.isNegative()) {
      throw new IllegalArgumentException("elapsed must not be negative");
    }
  }

  /**
   * A trace with no steps for an inquiry that did work is itself a defect — it means the recording was
   * not wired up, and the inquiry is not reconstructible. Query Mode inquiries legitimately have no
   * model or tool steps, so this is a diagnostic rather than an invariant.
   */
  public boolean isReconstructible() {
    return !steps.isEmpty() || terminalStatus != TerminalStatus.COMPLETED;
  }
}
