package com.example.eligibility.db;

import com.example.eligibility.api.SourceUnavailableException;
import com.example.eligibility.domain.BenefitLookupResult;
import com.example.eligibility.domain.EligibilityRepository;
import com.example.eligibility.domain.MemberSearch;
import com.example.eligibility.domain.model.Accumulator;
import com.example.eligibility.domain.model.AccumulatorScope;
import com.example.eligibility.domain.model.AccumulatorType;
import com.example.eligibility.domain.model.AdministrativeGender;
import com.example.eligibility.domain.model.Benefit;
import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.CoveragePeriod;
import com.example.eligibility.domain.model.CoverageStatus;
import com.example.eligibility.domain.model.CoveredStatus;
import com.example.eligibility.domain.model.FhirResourceType;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.MonetaryAmount;
import com.example.eligibility.domain.model.NetworkAffiliation;
import com.example.eligibility.domain.model.Percentage;
import com.example.eligibility.domain.model.PersonName;
import com.example.eligibility.domain.model.PlanYear;
import com.example.eligibility.domain.model.Service;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.SubscriberRelationship;
import com.example.eligibility.domain.model.Trilean;
import com.example.eligibility.domain.model.ids.CoverageId;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.domain.model.ids.PayerId;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * The SQL Server implementation of the domain port — the source of record for local development.
 *
 * <h2>Read-only, and structurally so</h2>
 *
 * <p>Every statement in this class is a {@code SELECT}; there is no {@code update} call on the template
 * anywhere. That is asserted by {@code SourceReadOnlyTest} rather than left to review, and it is the
 * <em>third</em> of three independent mechanisms: the port declares no write method, the connection pool
 * is read-only, and the database principal is {@code DENY}ed INSERT, UPDATE, DELETE and EXECUTE on the
 * schema. FR-018 therefore still holds because writing is impossible, not because nobody wrote the code.
 *
 * <h2>Where the care goes: NULL is not zero</h2>
 *
 * <p>JDBC is actively hostile to the FR-024 distinction. {@code ResultSet.getBigDecimal} returns
 * {@code null} for SQL NULL, but {@code getInt} returns {@code 0}, {@code getBoolean} returns
 * {@code false}, and {@code getDouble} returns {@code 0.0} — so the obvious accessor for a nullable
 * numeric column silently converts "the payer records no figure" into "the payer records nothing owed".
 * Every nullable read here goes through {@link #money}, {@link #nullableInt} or {@link #nullableBoolean},
 * which check {@code wasNull()} and return an absent value. There is no {@code getInt} or
 * {@code getBoolean} call in this file on a nullable column.
 *
 * <h2>What the schema stores</h2>
 *
 * <p>Domain values, not FHIR values: {@code IN_NETWORK} rather than {@code "in"}, precedence 1 rather
 * than an absent {@code order}. The normalisation the FHIR mappers perform happens once at seed time (see
 * {@code infra/sql-server/generate-source-data.py}), so no query re-derives it. One consequence worth
 * stating plainly: this path does <strong>not</strong> exercise {@code PatientMapper},
 * {@code CoverageMapper} or {@code BenefitMapper}. Those remain covered by their own tests and are used
 * by {@code HapiEligibilityRepository}, but a defect in them would not surface through this adapter.
 */
@Repository
@Profile("db")
public class SqlServerEligibilityRepository implements EligibilityRepository {

  /**
   * Member lookup by identifier.
   *
   * <p>Separate statements per criterion rather than one query with {@code (@p IS NULL OR col = @p)}
   * predicates. That idiom is a well-known way to get a plan compiled for one parameter shape and reused
   * for another, and here it would also make the FR-008 sufficiency rule invisible in the SQL — the shape
   * of the statement is the record of which searches are permitted.
   */
  private static final String BY_MEMBER_ID =
      """
      SELECT patient_id, member_id, family_name, given_name, birth_date, gender
      FROM source.member
      WHERE member_id = ?
      """;

  /** The only other permitted search: family name together with a date of birth (FR-008). */
  private static final String BY_NAME_AND_BIRTH_DATE =
      """
      SELECT patient_id, member_id, family_name, given_name, birth_date, gender
      FROM source.member
      WHERE family_name = ? AND birth_date = ?
      ORDER BY patient_id
      """;

  private static final String COVERAGES_BY_MEMBER_ID =
      """
      SELECT c.coverage_id, c.payer_id, c.plan_id, c.plan_name, c.group_number, c.status,
             c.period_start, c.period_end, c.subscriber_relationship, c.precedence, c.network
      FROM source.coverage c
      JOIN source.member m ON m.patient_id = c.patient_id
      WHERE m.member_id = ?
      ORDER BY c.precedence, c.coverage_id
      """;

  private static final String BENEFIT_BY_SERVICE =
      """
      SELECT benefit_id, coverage_id, service_system, service_code, service_display, excluded, network,
             authorization_required, copay_amount, copay_currency, coinsurance_percent,
             plan_year_start, plan_year_end, as_of
      FROM source.benefit
      WHERE coverage_id = ? AND service_system = ? AND service_code = ?
      """;

  private static final String ACCUMULATORS_BY_BENEFIT =
      """
      SELECT type, scope, allowed_amount, allowed_currency, used_amount, used_currency, as_of
      FROM source.accumulator
      WHERE benefit_id = ?
      ORDER BY type
      """;

  private final JdbcTemplate jdbc;

  /**
   * @param sourceJdbcTemplate the source-of-record template — <strong>the {@code @Qualifier} is
   *     load-bearing, not decoration.</strong> Two {@code JdbcTemplate} beans exist and the audit one is
   *     {@code @Primary}; Spring applies {@code @Primary} before falling back to matching the bean name
   *     against the parameter name, so without this annotation a parameter named
   *     {@code sourceJdbcTemplate} would still be handed the audit template and every member query would
   *     run against the audit database.
   */
  public SqlServerEligibilityRepository(
      @org.springframework.beans.factory.annotation.Qualifier("sourceJdbcTemplate") JdbcTemplate sourceJdbcTemplate) {
    this.jdbc = sourceJdbcTemplate;
  }

  @Override
  public List<Member> findMembers(MemberSearch search) {
    // The sufficiency rule is the caller's to enforce (FR-008); arriving here underspecified would mean
    // a table scan returning a candidate list nobody can act on.
    if (!search.isSufficient()) {
      throw new IllegalArgumentException("findMembers called with insufficient criteria: " + search.missingCriteria());
    }

    return query(
        () ->
            search.memberId().isPresent()
                ? jdbc.query(BY_MEMBER_ID, MEMBER, search.memberId().orElseThrow().value())
                : jdbc.query(
                    BY_NAME_AND_BIRTH_DATE,
                    MEMBER,
                    search.name().orElseThrow().family(),
                    java.sql.Date.valueOf(search.birthDate().orElseThrow())));
  }

  @Override
  public List<Coverage> findCoverages(MemberId memberId) {
    return query(() -> jdbc.query(COVERAGES_BY_MEMBER_ID, coverageMapper(memberId), memberId.value()));
  }

  @Override
  public BenefitLookupResult findBenefitDetail(
      MemberId memberId, CoverageId coverageId, Service service, LocalDate asOfDate) {

    return query(
        () -> {
          BenefitRow row;
          try {
            row =
                jdbc.queryForObject(
                    BENEFIT_BY_SERVICE,
                    BENEFIT,
                    coverageId.value(),
                    service.code().system(),
                    service.code().code());
          } catch (EmptyResultDataAccessException e) {
            // No row for this service under this coverage. An absence of information, NOT the plan
            // saying no — the caller keeps those distinct and so must this (FR-025).
            return BenefitLookupResult.unavailable();
          }

          if (row == null) {
            return BenefitLookupResult.unavailable();
          }

          Set<SourceRecordRef> references =
              Set.of(
                  SourceRecordRef.of(
                      FhirResourceType.COVERAGE_ELIGIBILITY_RESPONSE, "benefit/" + row.benefitId(), row.asOf()));

          if (row.excluded()) {
            // A definite exclusion. Terms are deliberately not carried: quoting a copay for a service
            // the plan excludes would invite the member to book it.
            return BenefitLookupResult.notCovered(
                new Benefit(
                    coverageId,
                    service,
                    CoveredStatus.NOT_COVERED,
                    row.network(),
                    MonetaryAmount.notRecorded(),
                    Optional.empty(),
                    Trilean.UNKNOWN,
                    row.asOf()),
                references);
          }

          Benefit benefit =
              new Benefit(
                  coverageId,
                  service,
                  CoveredStatus.COVERED,
                  row.network(),
                  row.copay(),
                  row.coinsurance(),
                  row.priorAuthorization(),
                  row.asOf());

          List<Accumulator> accumulators =
              jdbc.query(ACCUMULATORS_BY_BENEFIT, accumulatorMapper(row.planYear()), row.benefitId());

          return BenefitLookupResult.found(benefit, accumulators, references);
        });
  }

  /**
   * Run a query, translating an unreachable database into {@link SourceUnavailableException}.
   *
   * <p>The distinction is the same one the FHIR adapter draws and matters for the same reason: "no such
   * member" and "we could not reach the system that knows" must never collapse into each other. A
   * representative told "no such member" during an outage will repeat it to the person on the phone
   * (FR-036). An empty result is a legitimate answer and passes through untouched.
   */
  private static <T> T query(java.util.function.Supplier<T> work) {
    try {
      return work.get();
    } catch (DataAccessResourceFailureException e) {
      // Connection refused, pool exhausted, login failure — we do not know the answer.
      throw new SourceUnavailableException("source-of-record database unreachable", false, e);
    } catch (org.springframework.dao.QueryTimeoutException e) {
      throw new SourceUnavailableException("source-of-record database timed out", true, e);
    }
  }

  // ------------------------------------------------------------------ row mappers

  private static final RowMapper<Member> MEMBER =
      (rs, n) ->
          new Member(
              // NULL here is a dependent with no identifier of their own — a real shape, not bad data.
              Optional.ofNullable(rs.getString("member_id")).map(MemberId::new),
              new PersonName(
                  rs.getString("family_name"),
                  Optional.ofNullable(rs.getString("given_name")).map(List::of).orElseGet(List::of)),
              rs.getDate("birth_date").toLocalDate(),
              enumOrDefault(AdministrativeGender.class, rs.getString("gender"), AdministrativeGender.UNKNOWN),
              Optional.empty());

  private static RowMapper<Coverage> coverageMapper(MemberId memberId) {
    return (rs, n) -> {
      LocalDate start = rs.getDate("period_start").toLocalDate();
      java.sql.Date end = rs.getDate("period_end");
      return new Coverage(
          new CoverageId(rs.getString("coverage_id")),
          memberId,
          new PayerId(rs.getString("payer_id")),
          rs.getString("plan_id"),
          rs.getString("plan_name"),
          Optional.ofNullable(rs.getString("group_number")),
          enumOrDefault(CoverageStatus.class, rs.getString("status"), CoverageStatus.ENTERED_IN_ERROR),
          // A NULL end date is OPEN-ENDED, not expired. Reading it as "ended at the epoch" or refusing
          // the row would report an actively covered retiree as uncovered.
          end == null ? CoveragePeriod.openEnded(start) : CoveragePeriod.closed(start, end.toLocalDate()),
          enumOrDefault(
              SubscriberRelationship.class, rs.getString("subscriber_relationship"), SubscriberRelationship.OTHER),
          rs.getInt("precedence"), // NOT NULL with a CHECK (>= 1), so getInt is safe here.
          enumOrDefault(NetworkAffiliation.class, rs.getString("network"), NetworkAffiliation.UNKNOWN));
    };
  }

  private static RowMapper<Accumulator> accumulatorMapper(PlanYear planYear) {
    return (rs, n) ->
        new Accumulator(
            enumOrDefault(AccumulatorType.class, rs.getString("type"), AccumulatorType.DEDUCTIBLE),
            enumOrDefault(AccumulatorScope.class, rs.getString("scope"), AccumulatorScope.INDIVIDUAL),
            planYear,
            money(rs, "allowed_amount", "allowed_currency"),
            money(rs, "used_amount", "used_currency"),
            rs.getTimestamp("as_of").toInstant());
  }

  private static final RowMapper<BenefitRow> BENEFIT =
      (rs, n) ->
          new BenefitRow(
              rs.getString("benefit_id"),
              rs.getBoolean("excluded"), // NOT NULL by schema.
              enumOrDefault(NetworkAffiliation.class, rs.getString("network"), NetworkAffiliation.UNKNOWN),
              money(rs, "copay_amount", "copay_currency"),
              nullableDecimal(rs, "coinsurance_percent"),
              nullableBoolean(rs, "authorization_required"),
              new PlanYear(rs.getDate("plan_year_start").toLocalDate(), rs.getDate("plan_year_end").toLocalDate()),
              rs.getTimestamp("as_of").toInstant());

  /** One benefit row, before it becomes a domain {@code Benefit}. */
  private record BenefitRow(
      String benefitId,
      boolean excluded,
      NetworkAffiliation network,
      MonetaryAmount copay,
      Optional<BigDecimal> coinsurancePercent,
      Optional<Boolean> authorizationRequired,
      PlanYear planYear,
      Instant asOf) {

    Optional<Percentage> coinsurance() {
      return coinsurancePercent.map(Percentage::new);
    }

    Trilean priorAuthorization() {
      // Three-valued on purpose. An absent value means the payer did not say, and answering "no" on
      // its behalf sends a member to a procedure they may not get approved.
      return authorizationRequired.map(required -> required ? Trilean.YES : Trilean.NO).orElse(Trilean.UNKNOWN);
    }
  }

  // ------------------------------------------------------- null-safe primitives

  /**
   * A money pair, absent unless both halves are present.
   *
   * <p>The schema already forbids a half-present amount with a CHECK constraint, so the belt-and-braces
   * check here is about the failure being loud if that constraint is ever dropped: a currency with no
   * amount would otherwise construct a {@link MonetaryAmount} that throws deep in a row mapper.
   */
  private static MonetaryAmount money(ResultSet rs, String amountColumn, String currencyColumn)
      throws SQLException {
    BigDecimal amount = rs.getBigDecimal(amountColumn);
    String currency = rs.getString(currencyColumn);
    if (amount == null || currency == null || currency.isBlank()) {
      // NEVER BigDecimal.ZERO. This single line is the difference between telling a member their
      // deductible is untouched and telling them we do not know (FR-024).
      return MonetaryAmount.notRecorded();
    }
    try {
      return MonetaryAmount.recorded(amount, Currency.getInstance(currency.trim()));
    } catch (IllegalArgumentException e) {
      throw new IllegalStateException("unrecognised currency code in " + currencyColumn + ": " + currency, e);
    }
  }

  /** {@code getBigDecimal} already returns null for SQL NULL, unlike the primitive getters. */
  private static Optional<BigDecimal> nullableDecimal(ResultSet rs, String column) throws SQLException {
    return Optional.ofNullable(rs.getBigDecimal(column));
  }

  /**
   * A nullable {@code bit}.
   *
   * <p>{@code getBoolean} returns {@code false} for SQL NULL, which is why this exists: reading
   * {@code authorization_required} with the plain accessor would report "no prior authorization needed"
   * for every row where the payer simply did not say.
   */
  private static Optional<Boolean> nullableBoolean(ResultSet rs, String column) throws SQLException {
    boolean value = rs.getBoolean(column);
    return rs.wasNull() ? Optional.empty() : Optional.of(value);
  }

  /**
   * Parse a stored enum name, falling back rather than throwing.
   *
   * <p>The fallbacks are chosen to be the safe direction in each case: an unrecognised network is
   * {@code UNKNOWN} rather than in-network, an unrecognised status is {@code ENTERED_IN_ERROR} rather
   * than active. A row this service cannot fully interpret must not be interpreted generously.
   */
  private static <E extends Enum<E>> E enumOrDefault(Class<E> type, String value, E fallback) {
    if (value == null || value.isBlank()) {
      return fallback;
    }
    try {
      return Enum.valueOf(type, value.trim());
    } catch (IllegalArgumentException e) {
      return fallback;
    }
  }
}
