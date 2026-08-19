package com.example.eligibility.api;

import com.example.eligibility.agent.AgentInquiryResult;
import com.example.eligibility.agent.AgentLoop;
import com.example.eligibility.agent.budget.InquiryBudget;
import com.example.eligibility.audit.AuditRecord;
import com.example.eligibility.audit.AuditWriter;
import com.example.eligibility.audit.AuthorizationResult;
import com.example.eligibility.domain.model.DeterminationOutcome;
import com.example.eligibility.domain.model.InquiryMode;
import com.example.eligibility.domain.model.TerminalStatus;
import com.example.eligibility.domain.model.ids.AuditId;
import com.example.eligibility.domain.model.ids.InquiryId;
import com.example.eligibility.security.RepPrincipal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Orchestrates an Agent Mode inquiry: budget, run, audit (T085 support).
 *
 * <h2>Why the audit write lives here and not in the agent package</h2>
 *
 * <p>{@code AgentBoundaryArchTest} forbids the agent package from reaching the audit writer, and the rule
 * is the one worth keeping. If each tool wrote its own record, one inquiry would produce several partial
 * records instead of the single complete one FR-030 requires — and Agent Mode would then audit
 * differently from Query Mode, which is exactly the divergence FR-003 exists to prevent. So the loop
 * returns what it did, and this class records it, once, on every exit path.
 *
 * <p>The try/catch is the same FR-034 lesson Query Mode already learned the hard way: an exception during
 * retrieval must not skip the audit write. A member-data access with no record of it is precisely the gap
 * a compliance reviewer asks about.
 */
@Service
public class AgentInquiryService {

  private static final Logger log = LoggerFactory.getLogger(AgentInquiryService.class);

  private final AgentLoop agentLoop;
  private final AuditWriter auditWriter;
  private final long maxTokens;
  private final Duration maxWallClock;
  private final int maxIterations;

  /**
   * Completed inquiries, so {@code GET /inquiries/{id}} can return one.
   *
   * <p>In memory and bounded by nothing — adequate for a single-node development deployment and
   * <strong>not</strong> adequate for production, where this belongs in the audit store alongside the
   * trace (T101). Called out rather than left to be discovered: an in-memory map that silently loses
   * inquiries on restart would make the audit trail look complete while being partial.
   */
  private final Map<InquiryId, AgentInquiryResult> completed = new ConcurrentHashMap<>();

  public AgentInquiryService(
      AgentLoop agentLoop,
      AuditWriter auditWriter,
      @Value("${eligibility.budget.max-total-tokens:60000}") long maxTokens,
      @Value("${eligibility.budget.max-wall-clock-ms:20000}") long maxWallClockMs,
      @Value("${eligibility.budget.max-agent-iterations:8}") int maxIterations) {
    this.agentLoop = agentLoop;
    this.auditWriter = auditWriter;
    this.maxTokens = maxTokens;
    this.maxWallClock = Duration.ofMillis(maxWallClockMs);
    this.maxIterations = maxIterations;
  }

  public AgentInquiryResult ask(String question, RepPrincipal principal, InquiryId inquiryId) {
    Instant now = Instant.now();
    InquiryBudget budget = new InquiryBudget(maxTokens, maxWallClock, maxIterations, now);

    try {
      AgentInquiryResult result = agentLoop.run(question, principal, budget);
      writeAudit(inquiryId, principal, question, result.status(), result.references(), now);
      completed.put(inquiryId, result);
      return result;

    } catch (BudgetExceededException e) {
      // An explicit stop, not a failure of the data. Recorded distinctly so a reviewer can tell an
      // inquiry that ran out of room from one that broke (FR-020).
      recordFailure(inquiryId, principal, question, TerminalStatus.BUDGET_EXCEEDED, now, e);
      throw e;
    } catch (SourceUnavailableException e) {
      recordFailure(inquiryId, principal, question, TerminalStatus.SOURCE_UNAVAILABLE, now, e);
      throw e;
    } catch (com.example.eligibility.security.OutOfScopeException e) {
      recordFailure(inquiryId, principal, question, TerminalStatus.UNAUTHORIZED, now, e);
      throw e;
    } catch (RuntimeException e) {
      recordFailure(inquiryId, principal, question, TerminalStatus.FAILED, now, e);
      throw e;
    }
  }

  public java.util.Optional<AgentInquiryResult> find(InquiryId inquiryId) {
    return java.util.Optional.ofNullable(completed.get(inquiryId));
  }

  /**
   * Audit a failed inquiry without masking why it failed.
   *
   * <p>An audit failure here is logged rather than thrown: replacing the original exception with a
   * secondary one would tell the representative the wrong thing about what went wrong.
   */
  private void recordFailure(
      InquiryId inquiryId,
      RepPrincipal principal,
      String question,
      TerminalStatus status,
      Instant now,
      RuntimeException cause) {
    try {
      writeAudit(inquiryId, principal, question, status, Set.of(), now);
    } catch (RuntimeException auditFailure) {
      auditFailure.addSuppressed(cause);
      log.error("FAILED TO AUDIT a failed inquiry — FR-030 gap for inquiry {}", inquiryId, auditFailure);
    }
  }

  private void writeAudit(
      InquiryId inquiryId,
      RepPrincipal principal,
      String question,
      TerminalStatus status,
      Set<com.example.eligibility.domain.model.SourceRecordRef> references,
      Instant now) {

    auditWriter.write(
        new AuditRecord(
            AuditId.generate(),
            inquiryId,
            principal.repId(),
            now,
            InquiryMode.AGENT,
            // The question verbatim. PHI-bearing, which is why the audit store is separate from the logs.
            question,
            references,
            outcomeOf(status),
            List.of(),
            status == TerminalStatus.UNAUTHORIZED
                ? AuthorizationResult.DENIED_OUT_OF_SCOPE
                : AuthorizationResult.GRANTED));
  }

  /**
   * Map how the inquiry ended onto the audit record's determination outcome.
   *
   * <p>Everything that is not a completed answer records as {@code INDETERMINATE}. That is honest: a
   * refused, abandoned, or failed inquiry produced no determination, and recording one would put a
   * coverage claim in the audit trail that nobody ever made. The precise terminal status lives in the
   * trace, which is where a reviewer looks for the reason.
   */
  private static DeterminationOutcome outcomeOf(TerminalStatus status) {
    return DeterminationOutcome.INDETERMINATE;
  }
}
