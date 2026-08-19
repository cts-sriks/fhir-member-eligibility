package com.example.eligibility.api.dto;

import com.example.eligibility.agent.AgentInquiryResult;
import com.example.eligibility.audit.trace.TraceStep;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Agent Mode response body.
 *
 * <p>Three properties of this shape are load-bearing:
 *
 * <ul>
 *   <li><strong>{@code answer} may be null while the request succeeded.</strong> A refusal or an
 *       abstention is a real outcome; {@code status} carries it. A client that renders a null answer as
 *       an error would report the feature's most important safety behaviour as a fault.
 *   <li><strong>{@code references} is always present.</strong> Every stated determination shows the
 *       records behind it (SC-007), so there is no wire shape that drops them.
 *   <li><strong>{@code turns} exposes token usage per model call</strong>, including cache reads. Cost is
 *       an operational property a representative-facing team needs visible, not a hidden one.
 * </ul>
 */
public record InquiryResponse(
    UUID inquiryId,
    String mode,
    String status,
    String answer,
    String refusalCategory,
    List<DeterminationResponse.SourceRecordRefDto> references,
    List<TurnDto> turns,
    long totalTokens,
    long cacheReadTokens,
    String informationalDisclaimer) {

  public static InquiryResponse from(UUID inquiryId, AgentInquiryResult result) {
    return new InquiryResponse(
        inquiryId,
        "AGENT",
        result.status().name(),
        result.answer().orElse(null),
        result.refusalCategory().orElse(null),
        result.references().stream().map(DeterminationResponse.SourceRecordRefDto::from).toList(),
        result.trace().stream()
            .filter(TraceStep.ModelCall.class::isInstance)
            .map(TraceStep.ModelCall.class::cast)
            .map(TurnDto::from)
            .toList(),
        result.totalTokens(),
        result.cacheReadTokens(),
        // Required on every response (FR-006), agent mode included. The model is instructed to say it
        // too, but the disclaimer must not depend on the model remembering.
        DeterminationResponse.DISCLAIMER);
  }

  /** One model call. The tool invocations stay in the audit trace, not on the representative's screen. */
  public record TurnDto(
      Instant occurredAt,
      String stopReason,
      long inputTokens,
      long outputTokens,
      long cacheReadInputTokens,
      long elapsedMs) {

    static TurnDto from(TraceStep.ModelCall call) {
      return new TurnDto(
          call.occurredAt(),
          call.stopReason(),
          call.usage().inputTokens(),
          call.usage().outputTokens(),
          call.usage().cacheReadInputTokens(),
          call.elapsed().toMillis());
    }
  }
}
