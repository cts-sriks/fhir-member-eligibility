package com.example.eligibility.config;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Declares the audit datasource and template explicitly, as the primary pair.
 *
 * <h2>Why this class has to exist</h2>
 *
 * <p>Spring Boot's JDBC auto-configuration is conditional on <em>nothing else</em> having declared a bean
 * of the same type:
 *
 * <ul>
 *   <li>{@code DataSourceAutoConfiguration} — {@code @ConditionalOnMissingBean(DataSource.class)}
 *   <li>{@code JdbcTemplateAutoConfiguration} — {@code @ConditionalOnMissingBean(JdbcOperations.class)}
 * </ul>
 *
 * <p>So adding a second datasource for the source-of-record store did not give the context two of each. It
 * made Boot back off from <strong>both</strong>, leaving exactly one {@code DataSource} and one
 * {@code JdbcTemplate} — the source ones — and {@code AuditWriter} then tried to write audit rows into
 * {@code eligibility_source}, failing with "Invalid object name 'audit.audit_record'".
 *
 * <p>What makes this worth a class rather than a one-line fix is the near-miss. The observed failure was a
 * 500 on every request, which is loud and immediate. Had both databases happened to contain an
 * {@code audit.audit_record} table, the writes would have <em>succeeded</em> against the wrong store, and
 * the audit trail would have been silently split across two databases. That is an FR-030 gap no test
 * asserting "an audit row was written" would catch, because a row would have been written.
 *
 * <p>Both datasources are therefore declared explicitly here and in {@link SourceDataSourceConfig}, so the
 * wiring is stated rather than inferred, and identical whichever profile is active. Relying on an
 * auto-configuration back-off that flips with the profile is what caused the bug.
 *
 * <h2>@Primary is not sufficient on its own</h2>
 *
 * <p>Spring resolves an ambiguous injection point by type, then by {@code @Primary}, and only then by
 * matching bean name against parameter name. {@code @Primary} therefore beats name matching: a constructor
 * parameter literally named {@code sourceJdbcTemplate} would still be handed the primary bean. Consumers
 * of the source template must use an explicit {@code @Qualifier}, and
 * {@link com.example.eligibility.db.SqlServerEligibilityRepository} does.
 */
@Configuration
public class AuditDataSourceConfig {

  /** Bound from {@code spring.datasource} — the same keys Boot would have used. */
  @Bean
  @Primary
  @ConfigurationProperties("spring.datasource")
  public DataSourceProperties dataSourceProperties() {
    return new DataSourceProperties();
  }

  /**
   * @param dataSourceProperties qualified explicitly even though {@code @Primary} would resolve it
   *     correctly. Relying on {@code @Primary} here would mean the wiring reads the same as the source
   *     configuration's while behaving differently, and a reader comparing the two could not tell which
   *     store either one targets without knowing the resolution rules.
   */
  @Bean
  @Primary
  @ConfigurationProperties("spring.datasource.hikari")
  public HikariDataSource dataSource(
      @org.springframework.beans.factory.annotation.Qualifier("dataSourceProperties")
          DataSourceProperties dataSourceProperties) {
    return dataSourceProperties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
  }

  /**
   * The audit store's template.
   *
   * <p>Primary because it is what an unqualified injection should receive: the audit write happens on
   * every inquiry, and a forgotten qualifier must fail towards the compliance store rather than towards
   * member data.
   */
  @Bean
  @Primary
  public JdbcTemplate jdbcTemplate(
      @org.springframework.beans.factory.annotation.Qualifier("dataSource") DataSource dataSource) {
    return new JdbcTemplate(dataSource);
  }
}
