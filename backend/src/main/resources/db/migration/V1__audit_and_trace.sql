/*
 * V1 — audit records and inquiry traces.
 *
 * Satisfies FR-030 through FR-034 and constitution Principle II. Two tables with deliberately
 * different guarantees:
 *
 *   audit.audit_record  — the compliance record. An APPEND-ONLY LEDGER table: the engine rejects
 *                         UPDATE and DELETE regardless of permissions, including for sysadmin, and
 *                         ledger digests provide cryptographic tamper evidence. This is why no
 *                         application-level hash chain exists.
 *
 *   audit.inquiry_trace / audit.trace_step
 *                       — diagnostic detail (Principle II). Ordinary tables: higher volume, PHI-free,
 *                         and prunable under retention. Not ledger, because tamper evidence on a
 *                         debugging artefact would buy nothing and cost storage.
 *
 * PHI LIVES HERE, NOT IN LOGS (FR-032). audit_record.submitted_criteria_or_question holds the rep's
 * verbatim input and trace_step.detail must be redacted before insert.
 *
 * Verified against SQL Server 2022 Express 16.0.1190.2; ledger append-only, ISJSON check constraints,
 * and ACCELERATED_DATABASE_RECOVERY all confirmed available on that instance.
 */

/* =========================================================== audit record */

CREATE TABLE audit.audit_record
(
    audit_id                      UNIQUEIDENTIFIER NOT NULL
        CONSTRAINT pk_audit_record PRIMARY KEY,

    inquiry_id                    UNIQUEIDENTIFIER NOT NULL,

    /* Rep identity from the identity provider. Not a display name — a stable subject claim. */
    requester                     NVARCHAR(256)    NOT NULL,

    occurred_at                   DATETIME2(3)     NOT NULL,

    inquiry_mode                  NVARCHAR(16)     NOT NULL
        CONSTRAINT ck_audit_mode CHECK (inquiry_mode IN ('QUERY', 'AGENT')),

    /* PHI-bearing: the criteria or question exactly as submitted. */
    submitted_criteria_or_question NVARCHAR(MAX)   NOT NULL,

    /* JSON array of SourceRecordRef. Validity asserted rather than typed — SQL Server has no JSONB. */
    records_accessed              NVARCHAR(MAX)    NOT NULL
        CONSTRAINT ck_audit_records_json CHECK (ISJSON(records_accessed) = 1),

    /*
     * The six FR-004 outcomes. Constrained at the database because collapsing any two of these is the
     * feature's most damaging failure mode — NO_MEMBER_MATCH reported as COVERAGE_INACTIVE tells a
     * covered member they have no coverage.
     */
    outcome                       NVARCHAR(32)     NOT NULL
        CONSTRAINT ck_audit_outcome CHECK (outcome IN (
            'NO_MEMBER_MATCH', 'MULTIPLE_MEMBER_MATCH', 'NO_COVERAGE_ON_RECORD',
            'COVERAGE_ACTIVE',  'COVERAGE_INACTIVE',     'INDETERMINATE')),

    /* JSON array of QuotedAmount — exact figures shown, with provenance and as-of date (FR-031). */
    amounts_quoted                NVARCHAR(MAX)    NULL
        CONSTRAINT ck_audit_amounts_json CHECK (amounts_quoted IS NULL OR ISJSON(amounts_quoted) = 1),

    authorization_result          NVARCHAR(32)     NOT NULL
        CONSTRAINT ck_audit_authz CHECK (authorization_result IN ('GRANTED', 'DENIED_OUT_OF_SCOPE'))
)
WITH (LEDGER = ON (APPEND_ONLY = ON));
GO

CREATE INDEX ix_audit_record_inquiry     ON audit.audit_record (inquiry_id);
CREATE INDEX ix_audit_record_occurred_at ON audit.audit_record (occurred_at DESC);
CREATE INDEX ix_audit_record_requester   ON audit.audit_record (requester, occurred_at DESC);
GO

/* ============================================================ inquiry trace */

CREATE TABLE audit.inquiry_trace
(
    inquiry_id                 UNIQUEIDENTIFIER NOT NULL
        CONSTRAINT pk_inquiry_trace PRIMARY KEY,

    started_at                 DATETIME2(3)     NOT NULL,
    elapsed_ms                 BIGINT           NOT NULL
        CONSTRAINT ck_trace_elapsed CHECK (elapsed_ms >= 0),

    input_tokens               BIGINT           NOT NULL CONSTRAINT df_trace_in  DEFAULT 0,
    output_tokens              BIGINT           NOT NULL CONSTRAINT df_trace_out DEFAULT 0,

    /*
     * Recorded because a silently invalidated prompt cache raises no error — only cost and latency
     * that nobody attributes to the change that caused it (risk R-6).
     */
    cache_read_input_tokens    BIGINT           NOT NULL CONSTRAINT df_trace_cr  DEFAULT 0,
    cache_creation_input_tokens BIGINT          NOT NULL CONSTRAINT df_trace_cc  DEFAULT 0,

    /*
     * REFUSED (an API safety decline) is deliberately distinct from ABSTAINED (the agent correctly
     * declining to guess). Merging them would make SC-005 unmeasurable.
     */
    terminal_status            NVARCHAR(32)     NOT NULL
        CONSTRAINT ck_trace_terminal CHECK (terminal_status IN (
            'COMPLETED', 'ABSTAINED', 'BUDGET_EXCEEDED', 'SOURCE_UNAVAILABLE',
            'REFUSED',   'UNAUTHORIZED', 'FAILED'))
);
GO

CREATE TABLE audit.trace_step
(
    step_id      BIGINT           NOT NULL IDENTITY(1, 1)
        CONSTRAINT pk_trace_step PRIMARY KEY,

    inquiry_id   UNIQUEIDENTIFIER NOT NULL
        CONSTRAINT fk_trace_step_trace REFERENCES audit.inquiry_trace (inquiry_id),

    /* Explicit ordering — IDENTITY gaps and concurrent inserts make it unsafe to infer sequence. */
    step_seq     INT              NOT NULL,

    step_type    NVARCHAR(32)     NOT NULL
        CONSTRAINT ck_trace_step_type CHECK (step_type IN ('MODEL_CALL', 'TOOL_INVOCATION', 'BUDGET_CHECK')),

    occurred_at  DATETIME2(3)     NOT NULL,

    /* PHI-redacted step detail. Full values live in audit.audit_record. */
    detail       NVARCHAR(MAX)    NOT NULL
        CONSTRAINT ck_trace_step_json CHECK (ISJSON(detail) = 1),

    CONSTRAINT uq_trace_step_seq UNIQUE (inquiry_id, step_seq)
);
GO

CREATE INDEX ix_trace_step_inquiry ON audit.trace_step (inquiry_id, step_seq);
GO

/* ====================================================== a note on grants
 *
 * Grants are deliberately NOT here. An earlier version of this migration ended with
 * GRANT INSERT, SELECT / DENY UPDATE, DELETE on each table, and it failed at startup:
 *
 *   Cannot find the object 'audit_record', because it does not exist or you do not have permission.
 *
 * Flyway runs as eligibility_migrator, which holds db_ddladmin. That role can CREATE objects but
 * cannot GRANT permissions to other principals — granting requires ownership or db_securityadmin.
 *
 * Rather than widen the migrator's rights, the grants moved to infra/sql-server/provision-local.sql
 * as SCHEMA-level grants on audit. That is the better placement on its own merits: permissions are a
 * provisioning concern, they are applied once by an operator rather than on every migration, and a
 * schema-level grant is inherited by every table added later — so a future migration cannot
 * accidentally create an audit table the application can UPDATE.
 */
