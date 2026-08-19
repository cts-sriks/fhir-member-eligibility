package com.example.eligibility.db;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * FR-018 against the database: the source of record cannot be written to.
 *
 * <p>Introducing a SQL source threatened to turn that guarantee into a policy. It previously held
 * structurally — the port declares no write method and the HAPI client was built without write
 * capability, so there was no write path to forbid. A {@code JdbcTemplate} has {@code update} and
 * {@code execute} on it, and nothing in the type system stops a future change from calling them.
 *
 * <p>So the guarantee is reasserted here in two ways, one about the SQL and one about the API:
 *
 * <ol>
 *   <li>Every SQL statement the repository holds begins with {@code SELECT}. Read reflectively from the
 *       class's own constants, so a statement added later is covered without anyone updating this test.
 *   <li>No class in the {@code db} package calls a mutating {@code JdbcTemplate} method.
 * </ol>
 *
 * <p>Both are static checks. The third and actual mechanism —
 * {@code DENY INSERT, UPDATE, DELETE, EXECUTE ON SCHEMA::source} — is enforced by the database engine and
 * verified by {@code provision-source.sql}'s own output, because a permission a test asserts about itself
 * proves nothing.
 */
class SourceReadOnlyTest {

  @Test
  @DisplayName("every SQL statement in the repository is a SELECT")
  void allStatementsAreSelects() throws ReflectiveOperationException {
    List<String> statements = sqlConstantsOf(SqlServerEligibilityRepository.class);

    // Guards against the test passing because it found nothing — the failure mode these checks exist to
    // prevent. The repository has five queries; fewer than three means the reflection stopped working.
    assertThat(statements)
        .as("SQL constants discovered by reflection")
        .hasSizeGreaterThanOrEqualTo(3);

    for (String sql : statements) {
      String normalised = sql.strip().toUpperCase(Locale.ROOT);
      assertThat(normalised)
          .as("statement must be read-only (FR-018): %s", sql.strip())
          .startsWith("SELECT");
      // A CTE or a subquery could smuggle a write past the prefix check. These keywords have no
      // legitimate place in this class at all.
      assertThat(normalised)
          .as("statement must not mutate: %s", sql.strip())
          .doesNotContain(" INSERT ", " UPDATE ", " DELETE ", " MERGE ", " EXEC ", " TRUNCATE ");
    }
  }

  @Test
  @DisplayName("no class in the db package calls a mutating JdbcTemplate method")
  void noMutatingTemplateCalls() {
    JavaClasses classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.example.eligibility.db");

    noClasses()
        .should()
        .callMethodWhere(
            com.tngtech.archunit.core.domain.JavaCall.Predicates.target(
                    com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner(
                        com.tngtech.archunit.base.DescribedPredicate.describe(
                            "a Spring JDBC operations type",
                            javaClass -> javaClass.getName().startsWith("org.springframework.jdbc.core"))))
                .and(
                    com.tngtech.archunit.core.domain.JavaCall.Predicates.target(
                        com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching(
                            "update|batchUpdate|execute"))))
        .because(
            "FR-018 holds because no write path exists. A JdbcTemplate.update against the source of"
                + " record would make it a policy instead, and the DENY grant would be the only thing"
                + " left standing between a bug and modified member data")
        .allowEmptyShould(false)
        .check(classes);
  }

  /** The {@code static final String} SQL constants declared on a class. */
  private static List<String> sqlConstantsOf(Class<?> type) throws ReflectiveOperationException {
    List<String> found = new ArrayList<>();
    for (Field field : type.getDeclaredFields()) {
      if (field.getType() != String.class || !java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
        continue;
      }
      field.setAccessible(true);
      String value = (String) field.get(null);
      // Only actual statements, not column names or message fragments that happen to be constants.
      if (value != null && value.strip().toUpperCase(Locale.ROOT).startsWith("SELECT")) {
        found.add(value);
      } else if (value != null && looksLikeSql(value)) {
        // A constant that looks like SQL but does not start with SELECT is exactly what must fail.
        found.add(value);
      }
    }
    return found;
  }

  private static boolean looksLikeSql(String value) {
    String upper = value.strip().toUpperCase(Locale.ROOT);
    return upper.startsWith("INSERT")
        || upper.startsWith("UPDATE")
        || upper.startsWith("DELETE")
        || upper.startsWith("MERGE")
        || upper.startsWith("WITH")
        || upper.startsWith("EXEC");
  }
}
