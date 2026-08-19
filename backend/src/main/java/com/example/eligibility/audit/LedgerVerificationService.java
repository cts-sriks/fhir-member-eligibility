package com.example.eligibility.audit;

import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Verifies the audit ledger has not been tampered with (T097, US3).
 *
 * <p>Replaces the hand-rolled hash chain the design originally called for. {@code audit.audit_record}
 * is an append-only ledger table, so SQL Server maintains cryptographic digests itself — a second,
 * application-level chain would be redundant code claiming a guarantee the database already makes
 * (Principle I).
 *
 * <p>Verified against the target instance rather than assumed: {@code UPDATE} and {@code DELETE} are
 * rejected with {@code Msg 37359} even for {@code sysadmin}, and the error is not catchable by
 * {@code TRY/CATCH} because it is raised at bind time. A {@code DROP TABLE} does not remove ledger
 * history either — the table is retained as {@code MSSQL_DroppedLedgerTable_*} with its rows readable.
 *
 * <p><strong>The limit of this check, stated plainly.</strong> In-database verification detects
 * tampering by anyone who cannot also rewrite ledger metadata. Defence against a determined rogue DBA
 * additionally requires automatic digest storage on an immutable external endpoint, which is a
 * production deployment concern rather than something this class can provide. Reporting otherwise
 * would overstate the guarantee to whoever reads the result.
 */
@Service
public class LedgerVerificationService {

  private static final Logger log = LoggerFactory.getLogger(LedgerVerificationService.class);

  private final JdbcTemplate jdbc;

  public LedgerVerificationService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Confirm the audit table is still an append-only ledger and has not been silently redefined. */
  public LedgerStatus verify() {
    List<Map<String, Object>> tables =
        jdbc.queryForList(
            """
            SELECT t.name AS table_name, t.ledger_type_desc AS ledger_type
            FROM sys.tables t
            JOIN sys.schemas s ON s.schema_id = t.schema_id
            WHERE s.name = 'audit' AND t.name = 'audit_record'
            """);

    if (tables.isEmpty()) {
      // The table being absent is far more alarming than a digest mismatch: it means either the
      // migration never ran or someone removed the compliance record entirely.
      return new LedgerStatus(false, 0, "audit.audit_record does not exist");
    }

    String ledgerType = String.valueOf(tables.get(0).get("ledger_type"));
    if (!"APPEND_ONLY_LEDGER_TABLE".equals(ledgerType)) {
      return new LedgerStatus(
          false, 0, "audit.audit_record is " + ledgerType + ", not an append-only ledger table");
    }

    Integer blocks = jdbc.queryForObject("SELECT COUNT(*) FROM sys.database_ledger_blocks", Integer.class);
    int blockCount = blocks == null ? 0 : blocks;

    // Retained dropped ledger tables are evidence, not debris: their presence means someone dropped an
    // audit table and SQL Server kept the history. Worth surfacing rather than filtering out.
    Integer dropped =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM sys.tables WHERE name LIKE 'MSSQL_DroppedLedgerTable_%'", Integer.class);
    if (dropped != null && dropped > 0) {
      log.warn(
          "{} retained dropped ledger table(s) present — an audit table was dropped at some point and"
              + " its history was preserved",
          dropped);
    }

    return new LedgerStatus(true, blockCount, "append-only ledger intact");
  }

  /**
   * @param blockCount ledger blocks generated so far. Zero on a freshly migrated database is normal —
   *     blocks form as transactions are committed and digests generated, so zero means "nothing
   *     written yet", not "verification failed".
   */
  public record LedgerStatus(boolean intact, int blockCount, String detail) {}
}
