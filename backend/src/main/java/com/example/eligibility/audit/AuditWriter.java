package com.example.eligibility.audit;

import com.example.eligibility.domain.model.SourceRecordRef;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Inserts audit records. Insert-only, by design and by grant (T021).
 *
 * <p>There is no update or delete method here, and there could not usefully be one: the target is an
 * append-only ledger table whose engine rejects both regardless of permissions. The
 * {@code DENY UPDATE, DELETE} on the application principal is a second, independent mechanism.
 *
 * <p>No ORM. The audit path is insert-only against an immutable table, so dirty-checking, merge
 * semantics, and a first-level cache are all machinery for operations that cannot happen.
 *
 * <p><strong>A failed audit write must fail the inquiry.</strong> Swallowing it would produce exactly
 * the state FR-030 forbids — a member-data access with no record of it — and the representative would
 * see a normal answer with nothing behind it. The exception propagates.
 */
@Component
public class AuditWriter {

  private static final String INSERT =
      """
      INSERT INTO audit.audit_record
        (audit_id, inquiry_id, requester, occurred_at, inquiry_mode,
         submitted_criteria_or_question, records_accessed, outcome, amounts_quoted, authorization_result)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      """;

  private final JdbcTemplate jdbc;
  private final ObjectMapper objectMapper;

  public AuditWriter(JdbcTemplate jdbc, ObjectMapper objectMapper) {
    this.jdbc = jdbc;
    this.objectMapper = objectMapper;
  }

  public void write(AuditRecord record) {
    jdbc.update(
        INSERT,
        record.auditId().value(),
        record.inquiryId().value(),
        record.requester().value(),
        java.sql.Timestamp.from(record.occurredAt()),
        record.mode().name(),
        record.submittedCriteriaOrQuestion(),
        toJson(record.recordsAccessed().stream().map(AuditWriter::refToMap).toList()),
        record.outcome().name(),
        record.amountsQuoted().isEmpty() ? null : toJson(record.amountsQuoted()),
        record.authorizationResult().name());
  }

  private static java.util.Map<String, Object> refToMap(SourceRecordRef ref) {
    return java.util.Map.of(
        "resourceType", ref.resourceType().name(),
        "resourceId", ref.resourceId(),
        "retrievedAt", ref.retrievedAt().toString());
  }

  private String toJson(List<?> value) {
    try {
      return objectMapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      // The column carries an ISJSON check constraint, so malformed JSON would be rejected by the
      // database anyway. Failing here gives a clearer message than a constraint violation.
      throw new IllegalStateException("could not serialise audit payload", e);
    }
  }
}
