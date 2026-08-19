package com.example.eligibility.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.CoveragePeriod;
import com.example.eligibility.domain.model.CoverageStatus;
import com.example.eligibility.domain.model.NetworkAffiliation;
import com.example.eligibility.domain.model.SubscriberRelationship;
import com.example.eligibility.domain.model.ids.CoverageId;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.domain.model.ids.PayerId;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The truth table behind FR-001.
 *
 * <p>The stakes are asymmetric and worth stating: a false negative here tells a covered member they
 * have no coverage, and they may then decline care or pay out of pocket. That is why the boundary
 * dates are tested individually rather than sampled, and why the open-ended case has its own section.
 */
class CoverageActiveOnTest {

  private static final LocalDate START = LocalDate.of(2026, 1, 1);
  private static final LocalDate END = LocalDate.of(2026, 12, 31);

  private static Coverage coverage(CoverageStatus status, CoveragePeriod period) {
    return new Coverage(
        new CoverageId("C88120"),
        new MemberId("M10023481"),
        new PayerId("EXH"),
        "PPO-GOLD-2026",
        "Gold PPO 2026",
        Optional.of("GRP-4417"),
        status,
        period,
        SubscriberRelationship.SELF,
        1,
        NetworkAffiliation.IN_NETWORK);
  }

  private static Coverage activeClosed() {
    return coverage(CoverageStatus.ACTIVE, CoveragePeriod.closed(START, END));
  }

  @Nested
  @DisplayName("boundaries are inclusive on both ends")
  class Boundaries {

    @Test
    @DisplayName("the first day of the period is covered")
    void firstDayIsCovered() {
      // Off by one here and every member whose care falls on their effective date is told they are
      // uncovered. Asserted on its own rather than inside a range sweep so the failure is unambiguous.
      assertThat(activeClosed().isActiveOn(START)).isTrue();
    }

    @Test
    @DisplayName("the last day of the period is covered")
    void lastDayIsCovered() {
      assertThat(activeClosed().isActiveOn(END)).isTrue();
    }

    @Test
    @DisplayName("the day before the period is not covered")
    void dayBeforeIsNotCovered() {
      assertThat(activeClosed().isActiveOn(START.minusDays(1))).isFalse();
    }

    @Test
    @DisplayName("the day after the period is not covered")
    void dayAfterIsNotCovered() {
      assertThat(activeClosed().isActiveOn(END.plusDays(1))).isFalse();
    }

    @ParameterizedTest(name = "{0} -> active={1}")
    @CsvSource({
      "2025-12-31, false",
      "2026-01-01, true",
      "2026-01-02, true",
      "2026-06-15, true",
      "2026-12-30, true",
      "2026-12-31, true",
      "2027-01-01, false",
    })
    void acrossTheBoundary(LocalDate date, boolean expected) {
      assertThat(activeClosed().isActiveOn(date)).isEqualTo(expected);
    }
  }

  @Nested
  @DisplayName("an absent end date means open-ended, not expired")
  class OpenEnded {

    @Test
    @DisplayName("a coverage with no end date is active far into the future")
    void openEndedIsStillActive() {
      // The tempting bug is to treat a missing end as "ended". A retiree policy with no termination
      // date is the common real-world shape, and getting this wrong denies coverage to exactly the
      // members least able to argue with it.
      Coverage openEnded = coverage(CoverageStatus.ACTIVE, CoveragePeriod.openEnded(LocalDate.of(2019, 4, 1)));
      assertThat(openEnded.isActiveOn(LocalDate.of(2099, 1, 1))).isTrue();
    }

    @Test
    @DisplayName("a coverage with no end date is still not active before it starts")
    void openEndedRespectsItsStart() {
      Coverage openEnded = coverage(CoverageStatus.ACTIVE, CoveragePeriod.openEnded(LocalDate.of(2019, 4, 1)));
      assertThat(openEnded.isActiveOn(LocalDate.of(2019, 3, 31))).isFalse();
    }
  }

  @Nested
  @DisplayName("status gates the period")
  class StatusGating {

    @ParameterizedTest(name = "status {0} within period -> active={1}")
    @CsvSource({"ACTIVE, true", "CANCELLED, false", "DRAFT, false", "ENTERED_IN_ERROR, false"})
    void onlyActiveStatusCounts(CoverageStatus status, boolean expected) {
      Coverage c = coverage(status, CoveragePeriod.closed(START, END));
      assertThat(c.isActiveOn(LocalDate.of(2026, 6, 15))).isEqualTo(expected);
    }

    @ParameterizedTest
    @EnumSource(CoverageStatus.class)
    @DisplayName("no status is active outside its period")
    void noStatusEscapesThePeriod(CoverageStatus status) {
      // Guards the inverse mistake of the one above: a status check that short-circuits the date
      // check would report an ACTIVE-status policy as covering dates it does not.
      Coverage c = coverage(status, CoveragePeriod.closed(START, END));
      assertThat(c.isActiveOn(LocalDate.of(2020, 1, 1))).isFalse();
    }
  }

  @Nested
  @DisplayName("a single-day coverage is a real shape")
  class SingleDay {

    @Test
    @DisplayName("start equal to end covers exactly that day")
    void singleDayCoverage() {
      LocalDate day = LocalDate.of(2026, 2, 14);
      Coverage c = coverage(CoverageStatus.ACTIVE, CoveragePeriod.closed(day, day));
      assertThat(c.isActiveOn(day)).isTrue();
      assertThat(c.isActiveOn(day.minusDays(1))).isFalse();
      assertThat(c.isActiveOn(day.plusDays(1))).isFalse();
    }
  }
}
