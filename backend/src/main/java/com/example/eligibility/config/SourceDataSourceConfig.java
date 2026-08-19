package com.example.eligibility.config;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The second datasource: the source-of-record store (profile {@code db}).
 *
 * <p>Two datasources rather than two schemas in one database, because the two stores have genuinely
 * different rules. {@code eligibility_audit} is append-only with a six-year retention and INSERT+SELECT
 * for this principal; {@code eligibility_source} holds operational member data and is <strong>SELECT-only
 * to this principal</strong>. Collapsing them would force one privilege and retention model onto both.
 *
 * <p>The audit datasource stays {@code @Primary} so nothing that already injects a bare
 * {@link DataSource} or {@link JdbcTemplate} silently changes target. Everything here is qualified.
 *
 * <h2>read-only=true is not the guarantee</h2>
 *
 * <p>The connection is marked read-only, which is worth doing — the driver can then reject a write before
 * a round trip. But it is a client-side hint the application controls, and FR-018 must not rest on the
 * application choosing to behave. The actual guarantee is
 * {@code DENY INSERT, UPDATE, DELETE, EXECUTE ON SCHEMA::source} in {@code provision-source.sql}, which
 * the engine enforces regardless of what this process asks for. The flag is the second mechanism, not the
 * first.
 */
@Configuration
@Profile("db")
public class SourceDataSourceConfig {

  private static final Logger log = LoggerFactory.getLogger(SourceDataSourceConfig.class);

  /**
   * Bound from {@code eligibility.source.datasource}, using the same key names as
   * {@code spring.datasource} — {@code url}, {@code username}, {@code password},
   * {@code driver-class-name}.
   *
   * <p>Deliberately routed through {@link DataSourceProperties} rather than
   * {@code DataSourceBuilder} + {@code @ConfigurationProperties} directly. The latter binds onto the
   * {@link HikariDataSource} itself, which names the connection string {@code jdbcUrl} — so a
   * perfectly reasonable {@code url:} property binds to nothing and the pool fails at first use with
   * "jdbcUrl is required with driverClassName", long after startup has reported success.
   */
  @Bean
  @ConfigurationProperties("eligibility.source.datasource")
  public DataSourceProperties sourceDataSourceProperties() {
    return new DataSourceProperties();
  }

  /** Pool settings come from the nested {@code eligibility.source.datasource.hikari} block. */
  @Bean
  @ConfigurationProperties("eligibility.source.datasource.hikari")
  public HikariDataSource sourceDataSource(
      @org.springframework.beans.factory.annotation.Qualifier("sourceDataSourceProperties")
          DataSourceProperties sourceDataSourceProperties) {
    if (!org.springframework.util.StringUtils.hasText(sourceDataSourceProperties.getUrl())) {
      // Fail at startup, not at the first inquiry. An unset URL would otherwise surface as a 502 on a
      // representative's live call, indistinguishable from a real outage.
      throw new IllegalStateException(
          "eligibility.source.datasource.url is not set, but the 'db' profile is active. The source of"
              + " record is SQL Server under this profile — see infra/scripts/start-backend.ps1.");
    }
    HikariDataSource dataSource =
        sourceDataSourceProperties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    dataSource.setPoolName("source-pool");

    /*
     * Set in code, not left to configuration.
     *
     * FR-018 makes this store read-only in every environment, so it is an invariant of the adapter
     * rather than a deployment choice. A `read-only: true` property that must always be true is a
     * mandatory constant spelled across two files, and it adds a way to get it wrong for no benefit.
     *
     * Safe at this point: DataSourceBuilder returns an unstarted pool, and Hikari only rejects
     * setReadOnly once the pool has been sealed by its first getConnection.
     */
    dataSource.setReadOnly(true);
    return dataSource;
  }

  /**
   * @param sourceDataSource <strong>the {@code @Qualifier} is load-bearing.</strong> The audit
   *     datasource is also a {@link HikariDataSource} and is {@code @Primary}, and Spring applies
   *     {@code @Primary} before falling back to matching bean name against parameter name — so without
   *     this annotation, a parameter named {@code sourceDataSource} is handed the <em>audit</em> pool.
   *     That is not a hypothetical: it happened, and it surfaced as the read-only assertion below
   *     failing, because the audit pool is correctly writable. Every member query would otherwise have
   *     run against the audit database.
   */
  @Bean
  public JdbcTemplate sourceJdbcTemplate(
      @org.springframework.beans.factory.annotation.Qualifier("sourceDataSource")
          HikariDataSource sourceDataSource,
      @org.springframework.beans.factory.annotation.Qualifier("dataSource")
          HikariDataSource auditDataSource) {

    if (!sourceDataSource.isReadOnly()) {
      throw new IllegalStateException(
          "the source-of-record pool must be read-only (FR-018) and must not hand out writable"
              + " connections; SourceDataSourceConfig.sourceDataSource sets this");
    }

    /*
     * The guard that matters most in this class.
     *
     * Every injection point above is explicitly qualified, because @Primary beats parameter-name
     * matching and the audit beans are primary. Getting that wrong silently points the "source" pool at
     * the audit database — which happened three times while writing this, at three different injection
     * points, and each time the code still compiled and started.
     *
     * Qualifiers prevent it; this assertion *detects* it, which is the more durable protection. A future
     * refactor that adds a datasource, renames a bean, or drops a qualifier fails here with a clear
     * message instead of quietly serving member queries out of the compliance store.
     */
    if (java.util.Objects.equals(sourceDataSource.getJdbcUrl(), auditDataSource.getJdbcUrl())) {
      throw new IllegalStateException(
          "the source-of-record and audit datasources resolve to the SAME database ("
              + safeTarget(sourceDataSource.getJdbcUrl())
              + "). They are separate stores with different privileges and retention: check the"
              + " @Qualifier annotations in SourceDataSourceConfig and AuditDataSourceConfig.");
    }

    log.info(
        "source-of-record datasource read-only against {}",
        // Never the full URL: a JDBC URL can carry credentials in its query string.
        safeTarget(sourceDataSource.getJdbcUrl()));
    return new JdbcTemplate(sourceDataSource);
  }

  /** Host and database only. A JDBC URL's query string can hold a password, so it is never logged. */
  private static String safeTarget(String jdbcUrl) {
    if (jdbcUrl == null) {
      return "unknown";
    }
    int firstProperty = jdbcUrl.indexOf(';');
    String base = firstProperty < 0 ? jdbcUrl : jdbcUrl.substring(0, firstProperty);
    int database = jdbcUrl.indexOf("databaseName=");
    if (database < 0) {
      return base;
    }
    String tail = jdbcUrl.substring(database + "databaseName=".length());
    int end = tail.indexOf(';');
    return base + " database=" + (end < 0 ? tail : tail.substring(0, end));
  }
}
