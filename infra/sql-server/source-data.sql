/*
 * Source-of-record schema and synthetic seed data for local development.
 *
 * GENERATED FILE — do not edit by hand.
 *   Generator : infra/sql-server/generate-source-data.py
 *   Source    : the JSON bundles in infra/synthetic-data/seed
 *   Regenerate: python infra/sql-server/generate-source-data.py
 *
 * (The source path is spelled out rather than globbed because T-SQL nests block comments: a literal
 *  slash-star inside this header would open a nested comment and swallow the rest of the batch.)
 *
 * Run against the eligibility_source database as the migration principal:
 *   sqlcmd -S localhost,1433 -E -C -d eligibility_source -i infra/sql-server/source-data.sql
 *
 * WHY A SEPARATE DATABASE FROM eligibility_audit
 * ----------------------------------------------
 * Two different things with two different rules. The audit store is a compliance record: append-only,
 * six-year retention, INSERT+SELECT for the application. This is the operational source of record:
 * mutable by whoever maintains it, and SELECT-ONLY for the application (FR-018). Separate databases make
 * that a clean grant boundary instead of schema-level gymnastics, and stop a retention policy written for
 * one from being applied to the other.
 *
 * NULL IS NOT ZERO
 * ----------------
 * Every money column is nullable, and each is paired with a currency column under a CHECK constraint
 * that makes a half-present amount unrepresentable. This is the same invariant MonetaryAmount enforces in
 * Java, asserted at the other end of the pipe: an amount the payer does not record must reach a
 * representative as "not available" and never as $0.00 (FR-024). A NOT NULL DEFAULT 0 on any of these
 * columns would defeat the entire type in one line of DDL.
 */

:on error exit
SET NOCOUNT ON;
SET XACT_ABORT ON;

/* Required by the filtered index on source.member. sqlcmd connects with QUOTED_IDENTIFIER OFF, and
   SQL Server refuses to create a filtered index under that setting (Msg 1934). Set here rather than
   passed as sqlcmd -I, so the script produces the same schema however it is invoked. */
SET ANSI_NULLS ON;
SET QUOTED_IDENTIFIER ON;
GO

IF SCHEMA_ID('source') IS NULL
BEGIN
    EXEC('CREATE SCHEMA source AUTHORIZATION dbo;');
    PRINT 'created schema source';
END
GO

/* ------------------------------------------------------------------- schema */

/* Dropped child-first so the script is re-runnable. Development data only: there is nothing here worth
   migrating, and a full replace beats a migration chain nobody reads for a synthetic dataset. */
DROP TABLE IF EXISTS source.accumulator;
DROP TABLE IF EXISTS source.benefit;
DROP TABLE IF EXISTS source.coverage;
DROP TABLE IF EXISTS source.member;
DROP TABLE IF EXISTS source.insurance_plan;
DROP TABLE IF EXISTS source.organization;
GO

CREATE TABLE source.organization (
    payer_id  varchar(64)   NOT NULL CONSTRAINT pk_organization PRIMARY KEY,
    name      nvarchar(200) NOT NULL
);
GO

CREATE TABLE source.insurance_plan (
    plan_id   varchar(64)   NOT NULL CONSTRAINT pk_insurance_plan PRIMARY KEY,
    name      nvarchar(200) NOT NULL,
    payer_id  varchar(64)   NULL CONSTRAINT fk_plan_payer REFERENCES source.organization(payer_id)
);
GO

CREATE TABLE source.member (
    patient_id   varchar(64)   NOT NULL CONSTRAINT pk_member PRIMARY KEY,
    -- NULL for a dependent with no identifier of their own, reachable only through the subscriber.
    -- A real shape, not missing data, so this column is deliberately nullable.
    member_id    varchar(64)   NULL,
    family_name  nvarchar(200) NOT NULL,
    given_name   nvarchar(200) NULL,
    birth_date   date          NOT NULL,
    gender       varchar(16)   NOT NULL
);
GO

/* Filtered unique: at most one member per identifier, while still allowing many identifier-less
   dependents. A plain UNIQUE would permit only one such row in the entire table. */
CREATE UNIQUE INDEX ux_member_member_id
    ON source.member(member_id) WHERE member_id IS NOT NULL;

/* The FR-008 sufficiency rule permits exactly two searches, and this is the second of them. Indexed
   because a surname-plus-birth-date lookup is on the latency path for SC-001. */
CREATE INDEX ix_member_family_birth ON source.member(family_name, birth_date);
GO

CREATE TABLE source.coverage (
    coverage_id             varchar(64)   NOT NULL CONSTRAINT pk_coverage PRIMARY KEY,
    patient_id              varchar(64)   NOT NULL
        CONSTRAINT fk_coverage_member REFERENCES source.member(patient_id),
    payer_id                varchar(64)   NOT NULL,
    plan_id                 varchar(64)   NOT NULL,
    plan_name               nvarchar(200) NOT NULL,
    group_number            varchar(64)   NULL,
    status                  varchar(32)   NOT NULL,
    period_start            date          NOT NULL,
    -- NULL means OPEN-ENDED, not expired. Storing a sentinel far-future date here would be the same
    -- error as mapping an absent period.end to one: it reads as a real end date to every later query.
    period_end              date          NULL,
    subscriber_relationship varchar(32)   NOT NULL,
    precedence              int           NOT NULL
        CONSTRAINT ck_coverage_precedence CHECK (precedence >= 1),
    network                 varchar(32)   NOT NULL,
    CONSTRAINT ck_coverage_period CHECK (period_end IS NULL OR period_end >= period_start)
);
GO

CREATE INDEX ix_coverage_patient ON source.coverage(patient_id) INCLUDE (precedence);
GO

CREATE TABLE source.benefit (
    benefit_id             varchar(128)  NOT NULL CONSTRAINT pk_benefit PRIMARY KEY,
    coverage_id            varchar(64)   NOT NULL
        CONSTRAINT fk_benefit_coverage REFERENCES source.coverage(coverage_id),
    service_system         varchar(200)  NOT NULL,
    service_code           varchar(32)   NOT NULL,
    service_display        nvarchar(200) NULL,
    -- 1 means the plan EXCLUDES this service: a definite answer the member can act on. The absence of a
    -- row altogether is the different, weaker statement that we hold no benefit line (FR-025).
    excluded               bit           NOT NULL,
    network                varchar(32)   NOT NULL,
    -- NULL means the payer did not say. NOT NULL DEFAULT 0 here would tell members no prior
    -- authorization is needed when nobody knows, so the column is three-valued on purpose.
    authorization_required  bit          NULL,
    copay_amount           decimal(19,4) NULL,
    copay_currency         char(3)       NULL,
    coinsurance_percent    decimal(5,2)  NULL
        CONSTRAINT ck_benefit_coinsurance CHECK (coinsurance_percent BETWEEN 0 AND 100),
    plan_year_start        date          NOT NULL,
    plan_year_end          date          NOT NULL,
    as_of                  datetime2(3)  NOT NULL,
    CONSTRAINT ck_benefit_plan_year CHECK (plan_year_end >= plan_year_start),
    -- A bare number is not a money value. Amount and currency are present together or absent together.
    CONSTRAINT ck_benefit_copay_pair CHECK (
        (copay_amount IS NULL AND copay_currency IS NULL)
     OR (copay_amount IS NOT NULL AND copay_currency IS NOT NULL)),
    CONSTRAINT uq_benefit_service UNIQUE (coverage_id, service_system, service_code)
);
GO

CREATE TABLE source.accumulator (
    accumulator_id   varchar(160)  NOT NULL CONSTRAINT pk_accumulator PRIMARY KEY,
    benefit_id       varchar(128)  NOT NULL
        CONSTRAINT fk_accumulator_benefit REFERENCES source.benefit(benefit_id),
    type             varchar(32)   NOT NULL,
    scope            varchar(32)   NOT NULL,
    -- The limit and the amount consumed. NOT the remainder: that is derived at read time from these two
    -- and is the only computation this feature permits. Storing it would create a fourth figure able to
    -- disagree with the three it came from.
    allowed_amount   decimal(19,4) NULL,
    allowed_currency char(3)       NULL,
    used_amount      decimal(19,4) NULL,
    used_currency    char(3)       NULL,
    -- Separate from the benefit as-of time: balances are computed overnight and lag the terms (FR-023).
    as_of            datetime2(3)  NOT NULL,
    CONSTRAINT ck_accumulator_allowed_pair CHECK (
        (allowed_amount IS NULL AND allowed_currency IS NULL)
     OR (allowed_amount IS NOT NULL AND allowed_currency IS NOT NULL)),
    CONSTRAINT ck_accumulator_used_pair CHECK (
        (used_amount IS NULL AND used_currency IS NULL)
     OR (used_amount IS NOT NULL AND used_currency IS NOT NULL)),
    CONSTRAINT uq_accumulator UNIQUE (benefit_id, type, scope)
);
GO

/* --------------------------------------------------------------------- data */

BEGIN TRANSACTION;
GO

/* organization: 2 rows */
INSERT INTO source.organization (payer_id, name) VALUES
    (N'payer-example-health', N'Example Health Plan'),
    (N'payer-other-health', N'Other Health Plan');
GO

/* insurance_plan: 1 rows */
INSERT INTO source.insurance_plan (plan_id, name, payer_id) VALUES
    (N'plan-ppo-gold-2026', N'Gold PPO 2026', N'payer-example-health');
GO

/* member: 11 rows */
INSERT INTO source.member (patient_id, member_id, family_name, given_name, birth_date, gender) VALUES
    (N'pat-delgado-maria', N'M10023481', N'Delgado', N'Maria', N'1979-04-12', N'FEMALE'),
    (N'pat-nguyen-linh', N'M10044001', N'Nguyen', N'Linh', N'1988-03-02', N'FEMALE'),
    (N'pat-nguyen-binh', N'M10044002', N'Nguyen', N'Binh', N'1988-03-02', N'MALE'),
    (N'pat-nguyen-thanh', N'M10044003', N'Nguyen', N'Thanh', N'1972-11-19', N'MALE'),
    (N'pat-okafor-ada', N'M10055001', N'Okafor', N'Ada', N'1990-07-30', N'FEMALE'),
    (N'pat-schmidt-jonas', N'M10066001', N'Schmidt', N'Jonas', N'1965-02-08', N'MALE'),
    (N'pat-ferreira-lucas', N'M10077001', N'Ferreira', N'Lucas', N'1983-09-25', N'MALE'),
    (N'pat-haddad-noor', N'M10088001', N'Haddad', N'Noor', N'1995-12-03', N'FEMALE'),
    (N'pat-kowalski-eva', N'M10099002', N'Kowalski', N'Eva', N'1977-06-14', N'FEMALE'),
    (N'pat-tanaka-hiro', N'M10111001', N'Tanaka', N'Hiro', N'1958-01-21', N'MALE'),
    (N'pat-schmidt-mila', NULL, N'Schmidt', N'Mila', N'2026-02-14', N'FEMALE');
GO

/* coverage: 10 rows */
INSERT INTO source.coverage (coverage_id, patient_id, payer_id, plan_id, plan_name, group_number, status, period_start, period_end, subscriber_relationship, precedence, network) VALUES
    (N'cov-delgado-active', N'pat-delgado-maria', N'payer-example-health', N'PPO-GOLD-2026', N'Gold PPO 2026', N'GRP-4417', N'ACTIVE', N'2026-01-01', N'2026-12-31', N'SELF', 1, N'IN_NETWORK'),
    (N'cov-kowalski-active', N'pat-kowalski-eva', N'payer-example-health', N'PPO-GOLD-2026', N'Gold PPO 2026', NULL, N'ACTIVE', N'2026-01-01', N'2026-12-31', N'SELF', 1, N'IN_NETWORK'),
    (N'cov-ferreira-terminated', N'pat-ferreira-lucas', N'payer-example-health', N'PPO-SILVER-2024', N'Silver PPO 2024', NULL, N'CANCELLED', N'2024-01-01', N'2025-06-30', N'OTHER', 1, N'IN_NETWORK'),
    (N'cov-haddad-future', N'pat-haddad-noor', N'payer-example-health', N'PPO-GOLD-2027', N'Gold PPO 2027', NULL, N'ACTIVE', N'2027-01-01', N'2027-12-31', N'OTHER', 1, N'IN_NETWORK'),
    (N'cov-tanaka-openended', N'pat-tanaka-hiro', N'payer-example-health', N'PPO-RETIREE', N'Retiree PPO', NULL, N'ACTIVE', N'2019-04-01', NULL, N'OTHER', 1, N'IN_NETWORK'),
    (N'cov-schmidt-primary', N'pat-schmidt-jonas', N'payer-example-health', N'PPO-GOLD-2026', N'Gold PPO 2026', NULL, N'ACTIVE', N'2026-01-01', N'2026-12-31', N'SELF', 1, N'IN_NETWORK'),
    (N'cov-schmidt-secondary', N'pat-schmidt-jonas', N'payer-other-health', N'HMO-BASIC-2026', N'Basic HMO 2026', NULL, N'ACTIVE', N'2026-01-01', N'2026-12-31', N'OTHER', 2, N'OUT_OF_NETWORK'),
    (N'cov-schmidt-dependent', N'pat-schmidt-mila', N'payer-example-health', N'PPO-GOLD-2026', N'Gold PPO 2026', NULL, N'ACTIVE', N'2026-02-14', N'2026-12-31', N'CHILD', 1, N'IN_NETWORK'),
    (N'cov-nguyen-linh-active', N'pat-nguyen-linh', N'payer-example-health', N'PPO-GOLD-2026', N'Gold PPO 2026', NULL, N'ACTIVE', N'2026-01-01', N'2026-12-31', N'OTHER', 1, N'IN_NETWORK'),
    (N'cov-nguyen-binh-active', N'pat-nguyen-binh', N'payer-example-health', N'HMO-BASIC-2026', N'Basic HMO 2026', NULL, N'ACTIVE', N'2026-03-01', N'2026-12-31', N'OTHER', 1, N'IN_NETWORK');
GO

/* benefit: 5 rows */
INSERT INTO source.benefit (benefit_id, coverage_id, service_system, service_code, service_display, excluded, network, authorization_required, copay_amount, copay_currency, coinsurance_percent, plan_year_start, plan_year_end, as_of) VALUES
    (N'cer-delgado-cov-delgado-active-1', N'cov-delgado-active', N'http://www.ama-assn.org/go/cpt', N'70551', N'MRI brain without contrast', 0, N'IN_NETWORK', 1, 40.00, N'USD', 20.00, N'2026-01-01', N'2026-12-31', N'2026-08-15T02:00:00Z'),
    (N'cer-kowalski-cov-kowalski-active-1', N'cov-kowalski-active', N'http://www.ama-assn.org/go/cpt', N'70551', N'MRI brain without contrast', 0, N'IN_NETWORK', NULL, NULL, NULL, NULL, N'2026-01-01', N'2026-12-31', N'2026-08-15T02:00:00Z'),
    (N'cer-schmidt-cov-schmidt-primary-1', N'cov-schmidt-primary', N'http://www.ama-assn.org/go/cpt', N'99213', N'Office visit, established patient', 0, N'IN_NETWORK', 0, 0.00, N'USD', NULL, N'2026-01-01', N'2026-12-31', N'2026-08-15T02:00:00Z'),
    (N'cer-schmidt-cov-schmidt-primary-2', N'cov-schmidt-primary', N'http://www.ama-assn.org/go/cpt', N'15823', N'Blepharoplasty, cosmetic', 1, N'IN_NETWORK', NULL, NULL, NULL, NULL, N'2026-01-01', N'2026-12-31', N'2026-08-15T02:00:00Z'),
    (N'cer-tanaka-2027-cov-tanaka-openended-1', N'cov-tanaka-openended', N'http://www.ama-assn.org/go/cpt', N'70551', N'MRI brain without contrast', 0, N'OUT_OF_NETWORK', 1, NULL, NULL, 40.00, N'2027-01-01', N'2027-12-31', N'2026-08-15T02:00:00Z');
GO

/* accumulator: 6 rows */
INSERT INTO source.accumulator (accumulator_id, benefit_id, type, scope, allowed_amount, allowed_currency, used_amount, used_currency, as_of) VALUES
    (N'cer-delgado-cov-delgado-active-1-DEDUCTIBLE', N'cer-delgado-cov-delgado-active-1', N'DEDUCTIBLE', N'INDIVIDUAL', 1500.00, N'USD', 420.00, N'USD', N'2026-08-15T02:00:00Z'),
    (N'cer-delgado-cov-delgado-active-1-OUT_OF_POCKET_MAX', N'cer-delgado-cov-delgado-active-1', N'OUT_OF_POCKET_MAX', N'INDIVIDUAL', 6000.00, N'USD', 1310.00, N'USD', N'2026-08-15T02:00:00Z'),
    (N'cer-kowalski-cov-kowalski-active-1-DEDUCTIBLE', N'cer-kowalski-cov-kowalski-active-1', N'DEDUCTIBLE', N'INDIVIDUAL', 2000.00, N'USD', NULL, NULL, N'2026-08-15T02:00:00Z'),
    (N'cer-schmidt-cov-schmidt-primary-1-DEDUCTIBLE', N'cer-schmidt-cov-schmidt-primary-1', N'DEDUCTIBLE', N'INDIVIDUAL', 1500.00, N'USD', 1500.00, N'USD', N'2026-08-15T02:00:00Z'),
    (N'cer-schmidt-cov-schmidt-primary-1-OUT_OF_POCKET_MAX', N'cer-schmidt-cov-schmidt-primary-1', N'OUT_OF_POCKET_MAX', N'INDIVIDUAL', 6000.00, N'USD', 6000.00, N'USD', N'2026-08-15T02:00:00Z'),
    (N'cer-tanaka-2027-cov-tanaka-openended-1-DEDUCTIBLE', N'cer-tanaka-2027-cov-tanaka-openended-1', N'DEDUCTIBLE', N'INDIVIDUAL', 3000.00, N'USD', 0.00, N'USD', N'2026-08-15T02:00:00Z');
GO

COMMIT TRANSACTION;
GO

/* ------------------------------------------------------------- verification */

SELECT
      (SELECT COUNT(*) FROM source.organization) AS organization
    , (SELECT COUNT(*) FROM source.insurance_plan) AS insurance_plan
    , (SELECT COUNT(*) FROM source.member) AS member
    , (SELECT COUNT(*) FROM source.coverage) AS coverage
    , (SELECT COUNT(*) FROM source.benefit) AS benefit
    , (SELECT COUNT(*) FROM source.accumulator) AS accumulator;
GO

PRINT 'SOURCE_DATA_COMPLETE';
GO
