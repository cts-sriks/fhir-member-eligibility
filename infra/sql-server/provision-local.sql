/*
 * Local provisioning for the eligibility audit store.
 *
 * Creates the eligibility_audit database, a dedicated low-privilege application login, and the
 * migration principal. Run this ONCE, as a sysadmin, before the first Flyway migration.
 *
 *   sqlcmd -S localhost,1433 -E -C -v AppPassword="<strong-password>" -i infra/sql-server/provision-local.sql
 *
 * Windows integrated auth (-E) is used rather than `sa` deliberately: there is then no sysadmin
 * password to store, echo, or leak. Supply -U/-P instead only if the instance is Windows-auth-hostile.
 *
 * WHY A SEPARATE APPLICATION LOGIN
 * --------------------------------
 * The audit table is an append-only ledger table, so the engine rejects UPDATE and DELETE on it even
 * for sysadmin. The DENY below is therefore defence in depth rather than the whole guarantee — but it
 * is kept, because two independent mechanisms cost nothing here and the grant also documents intent.
 *
 * The application must NOT connect as sa. Beyond the audit table, a sysadmin connection would let the
 * service read and write everything else on the instance, which violates least privilege and the
 * constitution's Operational Constraints.
 */

:on error exit
SET NOCOUNT ON;
GO

/* ---------------------------------------------------------------- database */

IF DB_ID('eligibility_audit') IS NULL
BEGIN
    CREATE DATABASE eligibility_audit;
    PRINT 'created database eligibility_audit';
END
ELSE
    PRINT 'database eligibility_audit already exists — leaving it alone';
GO

/*
 * NOTE — no ACCELERATED_DATABASE_RECOVERY here.
 *
 * An earlier draft of this script enabled ADR on the assumption that ledger tables require it. That is
 * wrong on two counts: Express edition rejects ADR outright (Msg 12128), and append-only ledger tables
 * do not need it — verified by creating one on this instance before writing the migration.
 *
 * Left as a comment rather than deleted, because the failure mode was informative: the assertion that
 * caught it cost nothing, and a future reader on a non-Express edition may otherwise re-add it.
 */
GO

/* ------------------------------------------------------------------ logins */

/* Application login — least privilege. Password supplied via the -v AppPassword sqlcmd variable so it
   never appears in this file or in version control. */
IF NOT EXISTS (SELECT 1 FROM sys.server_principals WHERE name = 'eligibility_app')
BEGIN
    DECLARE @sql nvarchar(max) = N'CREATE LOGIN eligibility_app WITH PASSWORD = ' +
        QUOTENAME(N'$(AppPassword)', '''') + N', CHECK_POLICY = ON;';
    EXEC sp_executesql @sql;
    PRINT 'created login eligibility_app';
END
ELSE
    PRINT 'login eligibility_app already exists — password unchanged';
GO

/* Migration login — holds DDL rights so Flyway never runs as the application principal.
   Reuses the same supplied password locally; use distinct secrets outside development. */
IF NOT EXISTS (SELECT 1 FROM sys.server_principals WHERE name = 'eligibility_migrator')
BEGIN
    DECLARE @sql nvarchar(max) = N'CREATE LOGIN eligibility_migrator WITH PASSWORD = ' +
        QUOTENAME(N'$(AppPassword)', '''') + N', CHECK_POLICY = ON;';
    EXEC sp_executesql @sql;
    PRINT 'created login eligibility_migrator';
END
ELSE
    PRINT 'login eligibility_migrator already exists — password unchanged';
GO

/* ------------------------------------------------------- users and schemas */

USE eligibility_audit;
GO

IF NOT EXISTS (SELECT 1 FROM sys.database_principals WHERE name = 'eligibility_app')
BEGIN
    CREATE USER eligibility_app FOR LOGIN eligibility_app;
    PRINT 'created user eligibility_app';
END
GO

IF NOT EXISTS (SELECT 1 FROM sys.database_principals WHERE name = 'eligibility_migrator')
BEGIN
    CREATE USER eligibility_migrator FOR LOGIN eligibility_migrator;
    ALTER ROLE db_ddladmin ADD MEMBER eligibility_migrator;
    ALTER ROLE db_datareader ADD MEMBER eligibility_migrator;
    ALTER ROLE db_datawriter ADD MEMBER eligibility_migrator;
    PRINT 'created user eligibility_migrator with DDL rights';
END
GO

IF SCHEMA_ID('audit') IS NULL
BEGIN
    EXEC('CREATE SCHEMA audit AUTHORIZATION dbo;');
    PRINT 'created schema audit';
END
GO

/* Flyway needs to create its own history table; ledger DDL needs ALTER on the schema. */
GRANT CREATE TABLE, CREATE VIEW TO eligibility_migrator;
GRANT ALTER, SELECT, INSERT, UPDATE, DELETE ON SCHEMA::audit TO eligibility_migrator;
GRANT ALTER, SELECT, INSERT, UPDATE, DELETE ON SCHEMA::dbo   TO eligibility_migrator;
GO

/* -------------------------------------------------- application grants
 *
 * SCHEMA-level, so every table Flyway adds later inherits them automatically and no future migration
 * can create an audit table the application is able to modify.
 *
 * On audit.audit_record the DENY is redundant — it is an append-only ledger table and the engine
 * rejects UPDATE and DELETE regardless of permissions, verified as holding even for sysadmin. It is
 * kept as a second, independent mechanism and because the trace tables are ordinary tables where the
 * DENY is genuinely load-bearing.
 *
 * Retention pruning is therefore not the application's job; it runs under a maintenance principal.
 */
GRANT SELECT, INSERT ON SCHEMA::audit TO eligibility_app;
DENY UPDATE, DELETE ON SCHEMA::audit TO eligibility_app;
GO

/* ----------------------------------------------------------- verification */

SELECT
    CONCAT('database=',   DB_NAME()) AS check_database
  , CONCAT('adr_on=',     CONVERT(varchar(5), d.is_accelerated_database_recovery_on)) AS check_adr
  , CONCAT('app_sysadmin=', CONVERT(varchar(5), IS_SRVROLEMEMBER('sysadmin', 'eligibility_app'))) AS check_app_not_sysadmin
FROM sys.databases d
WHERE d.name = 'eligibility_audit';
GO

PRINT 'PROVISION_COMPLETE';
GO
