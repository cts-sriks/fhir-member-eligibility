package com.example.eligibility.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.eligibility.domain.model.PersonName;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.domain.model.ids.PayerId;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The FR-008 sufficiency rule (T036).
 *
 * <p>The rule is a disjunction — a member identifier, <em>or</em> a family name together with a date of
 * birth — and the failure it prevents is not an error but a useless success: against a five-million
 * member population, a surname-only search returns a candidate list no representative can act on, while
 * having already read that many member records.
 *
 * <p>Tested here on the domain type rather than through the HTTP layer, because both modes consult this
 * one method. A rule enforced at the controller would leave Agent Mode free to scan.
 */
class SearchCriteriaSufficiencyTest {

  private static final PersonName DELGADO = new PersonName("Delgado", List.of("Maria"));
  private static final LocalDate DOB = LocalDate.of(1979, 4, 12);

  private static MemberSearch search(
      Optional<MemberId> memberId, Optional<PersonName> name, Optional<LocalDate> birthDate) {
    return new MemberSearch(memberId, name, birthDate, Optional.empty());
  }

  @Nested
  @DisplayName("sufficient")
  class Sufficient {

    @Test
    @DisplayName("a member identifier alone is enough")
    void memberIdAlone() {
      assertThat(search(Optional.of(new MemberId("M10023481")), Optional.empty(), Optional.empty()).isSufficient())
          .isTrue();
    }

    @Test
    @DisplayName("family name together with a date of birth is enough")
    void nameAndBirthDate() {
      assertThat(search(Optional.empty(), Optional.of(DELGADO), Optional.of(DOB)).isSufficient()).isTrue();
    }

    @Test
    @DisplayName("nothing is missing when the criteria suffice")
    void nothingMissing() {
      assertThat(search(Optional.of(new MemberId("M10023481")), Optional.empty(), Optional.empty()).missingCriteria())
          .isEmpty();
    }
  }

  @Nested
  @DisplayName("insufficient")
  class Insufficient {

    @Test
    @DisplayName("a surname alone is refused, and the response names what is missing")
    void surnameAlone() {
      MemberSearch criteria = search(Optional.empty(), Optional.of(DELGADO), Optional.empty());

      assertThat(criteria.isSufficient()).isFalse();
      // Naming the gap matters: "invalid request" makes the representative guess, and they will guess
      // by adding a wildcard rather than a birth date.
      assertThat(criteria.missingCriteria()).containsExactly("birthDate");
    }

    @Test
    @DisplayName("a date of birth alone is refused")
    void birthDateAlone() {
      MemberSearch criteria = search(Optional.empty(), Optional.empty(), Optional.of(DOB));

      assertThat(criteria.isSufficient()).isFalse();
      assertThat(criteria.missingCriteria()).containsExactly("familyName");
    }

    @Test
    @DisplayName("no criteria at all is refused")
    void nothing() {
      MemberSearch criteria = search(Optional.empty(), Optional.empty(), Optional.empty());

      assertThat(criteria.isSufficient()).isFalse();
      assertThat(criteria.missingCriteria()).hasSize(2);
    }

    @Test
    @DisplayName("a payer identifier does not make an otherwise thin search sufficient")
    void payerDoesNotCount() {
      // A payer narrows the population but does not identify a person. Accepting it as a third route
      // would reintroduce the broad scan through the back door.
      MemberSearch criteria =
          new MemberSearch(
              Optional.empty(), Optional.of(DELGADO), Optional.empty(), Optional.of(new PayerId("payer-example-health")));

      assertThat(criteria.isSufficient()).isFalse();
    }

    @Test
    @DisplayName("a given name does not substitute for a date of birth")
    void givenNameDoesNotCount() {
      // PersonName carries given names, so a search for "Maria Delgado" looks specific. It is not:
      // given names are not indexed as identifying criteria and repeat freely within a surname.
      MemberSearch criteria =
          search(Optional.empty(), Optional.of(new PersonName("Delgado", List.of("Maria", "Elena"))), Optional.empty());

      assertThat(criteria.isSufficient()).isFalse();
      assertThat(criteria.missingCriteria()).containsExactly("birthDate");
    }
  }
}
