package com.example.eligibility.audit;

import com.example.eligibility.domain.model.DeterminationOutcome;
import com.example.eligibility.domain.model.InquiryMode;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.ids.AuditId;
import com.example.eligibility.domain.model.ids.InquiryId;
import com.example.eligibility.domain.model.ids.RepId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The durable record of a member-data access (FR-030, FR-031).
 *
 * <p>Written to an append-only ledger table: the engine rejects {@code UPDATE} and {@code DELETE} on
 * it regardless of permissions, verified as holding even for {@code sysadmin}. There is deliberately
 * no application-level hash chain — the ledger supplies tamper evidence, and a second hand-rolled
 * mechanism would be redundant code claiming a guarantee the database already makes.
 *
 * <p><strong>This object carries PHI.</strong> {@code submittedCriteriaOrQuestion} is the
 * representative's verbatim input. It belongs in the audit store and nowhere else — never a log line,
 * never a {@code Problem} body, never a trace step (FR-032).
 *
 * @param recordsAccessed every source record touched while answering, which is what makes an access
 *     reviewable rather than merely logged
 * @param amountsQuoted the exact figures shown to the representative, with provenance and as-of dates.
 *     Recorded because a later dispute turns on whether a number was read or computed
 */
public record AuditRecord(
    AuditId auditId,
    InquiryId inquiryId,
    RepId requester,
    Instant occurredAt,
    InquiryMode mode,
    String submittedCriteriaOrQuestion,
    Set<SourceRecordRef> recordsAccessed,
    DeterminationOutcome outcome,
    List<QuotedAmount> amountsQuoted,
    AuthorizationResult authorizationResult) {

  public AuditRecord {
    Objects.requireNonNull(auditId, "auditId");
    Objects.requireNonNull(inquiryId, "inquiryId");
    Objects.requireNonNull(requester, "requester");
    Objects.requireNonNull(occurredAt, "occurredAt");
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(outcome, "outcome");
    Objects.requireNonNull(authorizationResult, "authorizationResult");
    if (submittedCriteriaOrQuestion == null) {
      throw new IllegalArgumentException("submittedCriteriaOrQuestion must not be null");
    }
    recordsAccessed = Set.copyOf(Objects.requireNonNullElse(recordsAccessed, Set.<SourceRecordRef>of()));
    amountsQuoted = List.copyOf(Objects.requireNonNullElse(amountsQuoted, List.<QuotedAmount>of()));
  }

  @Override
  public String toString() {
    // PHI-bearing. A record that stringifies its own contents will eventually reach a log line.
    return "AuditRecord[" + auditId + ", inquiry=" + inquiryId + ", outcome=" + outcome + "]";
  }
}
