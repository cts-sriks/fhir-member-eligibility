#!/usr/bin/env python3
"""
Generate the source-of-record schema and seed data from the synthetic FHIR bundles.

Generated rather than hand-written for the same reason the status report is: the bundles in
infra/synthetic-data/seed/ are the canonical synthetic dataset, and a second hand-maintained copy of the
same members in SQL would drift from them within a day. Re-run this whenever the bundles change:

    python infra/sql-server/generate-source-data.py

Output: infra/sql-server/source-data.sql   (DDL + idempotent full-replace seed)

WHAT THIS SCRIPT DECIDES, AND WHY IT IS NOT A MECHANICAL TRANSLATION
-------------------------------------------------------------------
The database stores *domain* values, not FHIR values. FHIR's optionality and coding indirection exist to
make one wire format serve every payer; a payer's own database has no such problem, and carrying the
indirection inward would mean every query re-derived the same facts. So the normalisation the Java
mappers perform is applied here, once, at seed time:

  * Coverage.network "in"/"out" strings   -> IN_NETWORK / OUT_OF_NETWORK / UNKNOWN
  * relationship codings                  -> SELF / SPOUSE / CHILD / OTHER
  * absent Coverage.order                 -> precedence 1 (primary), never last
  * absent period.end                      -> NULL, meaning open-ended and NOT expired

The one thing that is NOT normalised away is absence. An amount the payer does not record stays NULL and
never becomes 0, and the schema carries CHECK constraints making a half-present money value
unrepresentable — the same invariant MonetaryAmount enforces in Java, at the other end of the pipe
(FR-024).
"""

from __future__ import annotations

import json
from decimal import Decimal
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
SEED_DIR = REPO / "infra" / "synthetic-data" / "seed"
OUT = REPO / "infra" / "sql-server" / "source-data.sql"

MEMBER_ID_SYSTEM = "http://example.org/member"


# ----------------------------------------------------------------- SQL literals


def q(value: str | None) -> str:
    """A quoted N-string literal, or NULL. Doubles embedded quotes."""
    if value is None:
        return "NULL"
    return "N'" + str(value).replace("'", "''") + "'"


def num(value) -> str:
    if value is None:
        return "NULL"
    # str(Decimal) rather than the float repr: 40.0 must reach the column as 40.00, and a float
    # round-trip on a currency value is a silent corruption of a figure the payer is held to.
    return str(Decimal(str(value)).quantize(Decimal("0.01")))


def bit(value: bool | None) -> str:
    if value is None:
        return "NULL"
    return "1" if value else "0"


# --------------------------------------------------------------- normalisation


def network_of(raw: str | None) -> str:
    if not raw:
        return "UNKNOWN"
    lowered = raw.strip().lower()
    if lowered.startswith("in"):
        return "IN_NETWORK"
    if lowered.startswith("out"):
        return "OUT_OF_NETWORK"
    # Unrecognised stays UNKNOWN rather than guessing. Presenting out-of-network terms as in-network
    # understates the member's cost by a wide margin (FR-022).
    return "UNKNOWN"


def relationship_of(coverage: dict) -> str:
    coding = coverage.get("relationship", {}).get("coding", [])
    code = (coding[0].get("code") if coding else None) or ""
    return {"self": "SELF", "spouse": "SPOUSE", "child": "CHILD"}.get(code.lower(), "OTHER")


def gender_of(patient: dict) -> str:
    return {"male": "MALE", "female": "FEMALE", "other": "OTHER"}.get(
        (patient.get("gender") or "").lower(), "UNKNOWN"
    )


def status_of(coverage: dict) -> str:
    return {
        "active": "ACTIVE",
        "cancelled": "CANCELLED",
        "draft": "DRAFT",
    }.get(coverage.get("status", ""), "ENTERED_IN_ERROR")


def class_of(coverage: dict, kind: str, field: str) -> str | None:
    for c in coverage.get("class", []):
        coding = c.get("type", {}).get("coding", [])
        if coding and coding[0].get("code") == kind:
            value = c.get(field)
            if value:
                return value
    return None


def id_part(reference: str | None) -> str | None:
    """The logical id out of a "Patient/pat-x" style reference."""
    if not reference:
        return None
    return reference.split("/")[-1]


def money(element: dict | None) -> tuple[str, str]:
    """A FHIR Money to (amount, currency) SQL literals. Anything else is absent, never zero."""
    if not element or element.get("value") is None:
        return "NULL", "NULL"
    currency = element.get("currency")
    if not currency:
        # A bare number is not a money value. Assuming USD would be a fabricated fact about a bill.
        return "NULL", "NULL"
    return num(element["value"]), q(currency)


def benefit_line(item: dict, code: str) -> dict | None:
    for b in item.get("benefit", []):
        coding = b.get("type", {}).get("coding", [])
        if coding and coding[0].get("code") == code:
            return b
    return None


# ------------------------------------------------------------------- extraction


def load_bundles() -> list[dict]:
    resources = []
    for path in sorted(SEED_DIR.glob("*.json")):
        bundle = json.loads(path.read_text(encoding="utf-8"))
        for entry in bundle.get("entry", []):
            resources.append(entry["resource"])
    return resources


def extract(resources: list[dict]) -> dict[str, list[tuple]]:
    orgs, plans, members, coverages, benefits, accumulators = [], [], [], [], [], []

    for r in resources:
        kind = r["resourceType"]

        if kind == "Organization":
            orgs.append((q(r["id"]), q(r.get("name") or r["id"])))

        elif kind == "InsurancePlan":
            owner = id_part((r.get("ownedBy") or {}).get("reference"))
            plans.append((q(r["id"]), q(r.get("name") or r["id"]), q(owner)))

        elif kind == "Patient":
            member_id = next(
                (
                    i.get("value")
                    for i in r.get("identifier", [])
                    if i.get("system") == MEMBER_ID_SYSTEM and i.get("value")
                ),
                None,
            )
            name = r["name"][0]
            given = (name.get("given") or [None])[0]
            members.append(
                (
                    q(r["id"]),
                    q(member_id),
                    q(name["family"]),
                    q(given),
                    q(r["birthDate"]),
                    q(gender_of(r)),
                )
            )

        elif kind == "Coverage":
            payer = id_part((r.get("payor") or [{}])[0].get("reference"))
            period = r.get("period", {})
            order = r.get("order")
            coverages.append(
                (
                    q(r["id"]),
                    q(id_part(r["beneficiary"]["reference"])),
                    q(payer),
                    q(class_of(r, "plan", "value") or "UNKNOWN"),
                    q(class_of(r, "plan", "name") or "Unknown plan"),
                    q(class_of(r, "group", "value")),
                    q(status_of(r)),
                    q(period.get("start")),
                    q(period.get("end")),
                    q(relationship_of(r)),
                    str(order if order and order > 0 else 1),
                    q(network_of(r.get("network"))),
                )
            )

        elif kind == "CoverageEligibilityResponse":
            created = r["created"]
            for ins in r.get("insurance", []):
                coverage_id = id_part(ins["coverage"]["reference"])
                bp = ins.get("benefitPeriod", {})
                if not bp.get("start") or not bp.get("end"):
                    # A balance whose plan year is unknown cannot be checked against a service date, so
                    # the whole line is skipped rather than stored with a guessed year (FR-027).
                    continue

                for n, item in enumerate(ins.get("item", []), start=1):
                    coding = item["productOrService"]["coding"][0]
                    benefit_id = f"{r['id']}-{coverage_id}-{n}"

                    copay = benefit_line(item, "copay")
                    copay_amount, copay_currency = money(
                        copay.get("allowedMoney") if copay else None
                    )

                    coins = benefit_line(item, "coinsurance")
                    coins_pct = (
                        num(coins["allowedUnsignedInt"])
                        if coins and coins.get("allowedUnsignedInt") is not None
                        else "NULL"
                    )

                    unit = item.get("unit", {}).get("coding", [{}])[0].get("code", "")
                    scope = "FAMILY" if unit.lower() == "family" else "INDIVIDUAL"

                    benefits.append(
                        (
                            q(benefit_id),
                            q(coverage_id),
                            q(coding["system"]),
                            q(coding["code"]),
                            q(coding.get("display")),
                            bit(bool(item.get("excluded"))),
                            q(network_of((item.get("network", {}).get("coding") or [{}])[0].get("code"))),
                            bit(item.get("authorizationRequired")),
                            copay_amount,
                            copay_currency,
                            coins_pct,
                            q(bp["start"]),
                            q(bp["end"]),
                            q(created),
                        )
                    )

                    for code, acc_type in (
                        ("deductible", "DEDUCTIBLE"),
                        ("out-of-pocket", "OUT_OF_POCKET_MAX"),
                    ):
                        line = benefit_line(item, code)
                        if not line:
                            continue
                        allowed_amount, allowed_currency = money(line.get("allowedMoney"))
                        used_amount, used_currency = money(line.get("usedMoney"))
                        accumulators.append(
                            (
                                q(f"{benefit_id}-{acc_type}"),
                                q(benefit_id),
                                q(acc_type),
                                q(scope),
                                allowed_amount,
                                allowed_currency,
                                used_amount,
                                used_currency,
                                q(created),
                            )
                        )

    return {
        "organization": orgs,
        "insurance_plan": plans,
        "member": members,
        "coverage": coverages,
        "benefit": benefits,
        "accumulator": accumulators,
    }


# ----------------------------------------------------------------------- output

HEADER = """\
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
"""

COLUMNS = {
    "organization": "payer_id, name",
    "insurance_plan": "plan_id, name, payer_id",
    "member": "patient_id, member_id, family_name, given_name, birth_date, gender",
    "coverage": (
        "coverage_id, patient_id, payer_id, plan_id, plan_name, group_number, status, "
        "period_start, period_end, subscriber_relationship, precedence, network"
    ),
    "benefit": (
        "benefit_id, coverage_id, service_system, service_code, service_display, excluded, network, "
        "authorization_required, copay_amount, copay_currency, coinsurance_percent, "
        "plan_year_start, plan_year_end, as_of"
    ),
    "accumulator": (
        "accumulator_id, benefit_id, type, scope, allowed_amount, allowed_currency, "
        "used_amount, used_currency, as_of"
    ),
}

ORDER = ["organization", "insurance_plan", "member", "coverage", "benefit", "accumulator"]


def main() -> int:
    if not SEED_DIR.exists():
        print(f"seed directory not found: {SEED_DIR}")
        return 1

    rows = extract(load_bundles())

    parts = [HEADER]
    for table in ORDER:
        data = rows[table]
        parts.append(f"/* {table}: {len(data)} rows */")
        if not data:
            # A silently empty table would make every edge-case demo pass vacuously.
            parts.append(f"RAISERROR('no rows generated for source.{table}', 16, 1);\nGO\n")
            continue
        parts.append(f"INSERT INTO source.{table} ({COLUMNS[table]}) VALUES")
        parts.append(",\n".join("    (" + ", ".join(r) + ")" for r in data) + ";")
        parts.append("GO\n")

    counts = "\n".join(
        f"    , (SELECT COUNT(*) FROM source.{t}) AS {t}" if i else f"      (SELECT COUNT(*) FROM source.{t}) AS {t}"
        for i, t in enumerate(ORDER)
    )

    parts.append("COMMIT TRANSACTION;\nGO\n")
    parts.append("/* ------------------------------------------------------------- verification */\n")
    parts.append("SELECT\n" + counts + ";\nGO\n")
    parts.append("PRINT 'SOURCE_DATA_COMPLETE';\nGO")

    OUT.write_text("\n".join(parts) + "\n", encoding="utf-8")

    print(f"wrote {OUT.relative_to(REPO)}")
    for table in ORDER:
        print(f"  {table:16} {len(rows[table]):3} rows")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
