/*
 * Local provisioning for the eligibility SOURCE-OF-RECORD store.
 *
 * Creates the eligibility_source database and grants on it. Run ONCE as a sysadmin, after
 * provision-local.sql (which creates the two logins this script grants to):
 *
 *   sqlcmd -S localhost,1433 -E -C -i infra/sql-server/provision-source.sql
 *
 * Then load the schema and synthetic data:
 *
 *   sqlcmd -S localhost,1433 -E -C -d eligibility_source -i infra/sql-server/source-data.sql
 *
 * WHY THIS IS A SECOND DATABASE
 * -----------------------------
 * eligibility_audit is a compliance record: append-only, six-year retention, INSERT+SELECT for the
 * application. This is operational member data: maintained by whoever owns the membership system, and
 * read-only to this service. Two different lifecycles, two different privilege models, two different
 * backup and retention policies — a single database would force one set of rules onto both, and the
 * likeliest casualty is the retention policy, applied to member data it was never written for.
 *
 * WHY THE APPLICATION GETS SELECT AND NOTHING ELSE
 * ------------------------------------------------
 * FR-018 says the feature is read-only against the source of record. Until now that held *structurally*:
 * the port has no write method and the HAPI client was built without write capability, so there was no
 * write path to authorize or forbid. Introducing a database threatens to downgrade that guarantee into a
 * policy — "we don't write" instead of "we can't".
 *
 * The grants below keep it a guarantee. The application principal gets SELECT on the schema and is
 * explicitly DENYed everything else, so an INSERT reaching the database is refused by the engine rather
 * than relied upon not to exist. DENY beats any later role membership, including one added by a
 * well-meaning DBA, because DENY wins over GRANT in SQL Server's permission resolution.
 *
 * The application must NOT connect as sa: DENY does not bind sysadmin, and a sysadmin connection would
 * silently void everything above.
 */

:on error exit
SET NOCOUNT ON;
GO

/* ---------------------------------------------------------------- database */

IF DB_ID('eligibility_source') IS NULL
BEGIN
    CREATE DATABASE eligibility_source;
    PRINT 'created database eligibility_source';
END
ELSE
    PRINT 'database eligibility_source already exists — leaving it alone';
GO

USE eligibility_source;
GO

/* ------------------------------------------------------- users and schema */

IF NOT EXISTS (SELECT 1 FROM sys.database_principals WHERE name = 'eligibility_app')
BEGIN
    CREATE USER eligibility_app FOR LOGIN eligibility_app;
    PRINT 'created user eligibility_app';
END
GO

/* The maintainer of the membership data. Locally this is also the principal that loads source-data.sql;
   in a real deployment it would be whatever system owns member records — never this service. */
IF NOT EXISTS (SELECT 1 FROM sys.database_principals WHERE name = 'eligibility_migrator')
BEGIN
    CREATE USER eligibility_migrator FOR LOGIN eligibility_migrator;
    ALTER ROLE db_owner ADD MEMBER eligibility_migrator;
    PRINT 'created user eligibility_migrator with db_owner (loads and maintains the dataset)';
END
GO

IF SCHEMA_ID('source') IS NULL
BEGIN
    EXEC('CREATE SCHEMA source AUTHORIZATION dbo;');
    PRINT 'created schema source';
END
GO

/* ---------------------------------------------------- application grants
 *
 * SCHEMA-level, so a table added by a later change inherits both the GRANT and the DENY automatically.
 * A table-level grant would leave every future table ungoverned until someone remembered.
 */
GRANT SELECT ON SCHEMA::source TO eligibility_app;
DENY INSERT, UPDATE, DELETE ON SCHEMA::source TO eligibility_app;

/* EXECUTE is denied too. A stored procedure would otherwise be a write path the DENY above does not
   cover: the procedure executes with its owner's rights, not the caller's. */
DENY EXECUTE ON SCHEMA::source TO eligibility_app;
GO

/* ----------------------------------------------------------- verification
 *
 * Asserts the guarantee rather than trusting the script ran. A read-only claim nobody checked is how
 * "cannot write" quietly becomes "does not write".
 */
SELECT
      CONCAT('database=', DB_NAME())                                                    AS check_database
    , CONCAT('app_sysadmin=', CONVERT(varchar(5), IS_SRVROLEMEMBER('sysadmin', 'eligibility_app'))) AS check_app_not_sysadmin
    , CONCAT('select_granted=', CONVERT(varchar(5), CASE WHEN EXISTS (
          SELECT 1 FROM sys.database_permissions p
          JOIN sys.database_principals u ON u.principal_id = p.grantee_principal_id
          WHERE u.name = 'eligibility_app' AND p.permission_name = 'SELECT'
            AND p.state_desc = 'GRANT' AND p.major_id = SCHEMA_ID('source')) THEN 1 ELSE 0 END))     AS check_select_granted
    , CONCAT('writes_denied=', CONVERT(varchar(5), (
          SELECT COUNT(*) FROM sys.database_permissions p
          JOIN sys.database_principals u ON u.principal_id = p.grantee_principal_id
          WHERE u.name = 'eligibility_app' AND p.state_desc = 'DENY'
            AND p.major_id = SCHEMA_ID('source')
            AND p.permission_name IN ('INSERT', 'UPDATE', 'DELETE', 'EXECUTE'))))                   AS check_writes_denied;
GO

PRINT 'PROVISION_SOURCE_COMPLETE  (expect writes_denied=4)';
GO
