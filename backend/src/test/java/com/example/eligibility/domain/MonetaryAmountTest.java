package com.example.eligibility.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.eligibility.domain.model.MonetaryAmount;
import com.example.eligibility.domain.model.Provenance;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The FR-024 type. These tests exist because the failure they guard against is not a crash — it is a
 * representative reading "$0.00" and telling a member a service is free.
 */
class MonetaryAmountTest {

  private static final Currency USD = Currency.getInstance("USD");

  @Nested
  @DisplayName("absent is not zero")
  class AbsentIsNotZero {

    @Test
    @DisplayName("an unavailable amount is never equal to a recorded zero")
    void unavailableNeverEqualsRecordedZero() {
      MonetaryAmount unavailable = MonetaryAmount.notRecorded();
      MonetaryAmount recordedZero = MonetaryAmount.recorded(BigDecimal.ZERO, USD);

      // The single most important assertion in this class. If these ever compare equal, every
      // downstream availability check silently collapses and FR-024 is unenforceable.
      assertThat(unavailable).isNotEqualTo(recordedZero);
      assertThat(unavailable.isAvailable()).isFalse();
      assertThat(recordedZero.isAvailable()).isTrue();
    }

    @Test
    @DisplayName("only a present zero counts as a recorded zero")
    void recordedZeroIsDistinguishable() {
      assertThat(MonetaryAmount.recorded(BigDecimal.ZERO, USD).isRecordedZero()).isTrue();
      assertThat(MonetaryAmount.recorded(new BigDecimal("0.00"), USD).isRecordedZero()).isTrue();
      assertThat(MonetaryAmount.notRecorded().isRecordedZero()).isFalse();
      assertThat(MonetaryAmount.recorded(new BigDecimal("40.00"), USD).isRecordedZero()).isFalse();
    }

    @Test
    @DisplayName("an unavailable amount carries no currency and no value to accidentally read")
    void unavailableExposesNothing() {
      MonetaryAmount unavailable = MonetaryAmount.notRecorded();
      assertThat(unavailable.amount()).isEmpty();
      assertThat(unavailable.currency()).isEmpty();
    }
  }

  @Nested
  @DisplayName("construction invariants")
  class ConstructionInvariants {

    // Assertions below match the field names, not the prose. An earlier version matched a fragment of
    // the sentence and failed on a single missing word while the invariant it was checking held
    // perfectly — a test that breaks when the wording is reworded is testing the wrong thing.

    @Test
    @DisplayName("a value without a currency is not a money value")
    void amountWithoutCurrencyRejected() {
      assertThatThrownBy(
              () ->
                  new MonetaryAmount(
                      Optional.of(new BigDecimal("10.00")), Optional.empty(), Provenance.RECORDED))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("amount and currency");
    }

    @Test
    @DisplayName("a currency without a value is not a money value either")
    void currencyWithoutAmountRejected() {
      assertThatThrownBy(
              () -> new MonetaryAmount(Optional.empty(), Optional.of(USD), Provenance.RECORDED))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("amount and currency");
    }

    @Test
    @DisplayName("an empty DERIVED amount is rejected — it would claim a computation it cannot show")
    void emptyDerivedRejected() {
      assertThatThrownBy(
              () -> new MonetaryAmount(Optional.empty(), Optional.empty(), Provenance.DERIVED))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("DERIVED amount must carry a value");
    }
  }

  @Nested
  @DisplayName("provenance")
  class ProvenanceTracking {

    @Test
    @DisplayName("recorded and derived amounts are distinguishable even with identical values")
    void provenanceSurvivesEqualValues() {
      MonetaryAmount recorded = MonetaryAmount.recorded(new BigDecimal("1080.00"), USD);
      MonetaryAmount derived = MonetaryAmount.derived(new BigDecimal("1080.00"), USD);

      // Same number, different claim about where it came from. A display surface must be able to tell
      // them apart, because a derived figure has to be shown with its inputs.
      assertThat(recorded).isNotEqualTo(derived);
      assertThat(recorded.isDerived()).isFalse();
      assertThat(derived.isDerived()).isTrue();
    }
  }

  @Nested
  @DisplayName("diagnostics")
  class Diagnostics {

    @Test
    @DisplayName("toString does not render an unavailable amount as a number")
    void toStringDoesNotFabricateAZero() {
      // A diagnostic string that reads like "0" is one copy-paste away from a display surface.
      assertThat(MonetaryAmount.notRecorded().toString()).contains("not recorded").doesNotContain("0");
    }
  }
}
