package com.example.eligibility.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.eligibility.domain.model.Accumulator;
import com.example.eligibility.domain.model.AccumulatorScope;
import com.example.eligibility.domain.model.AccumulatorType;
import com.example.eligibility.domain.model.MonetaryAmount;
import com.example.eligibility.domain.model.PlanYear;
import com.example.eligibility.domain.model.Provenance;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The single permitted derivation (T104).
 *
 * <p>{@code remaining()} is the only computation anywhere in this feature, so the interesting cases are
 * all the ones where it must <em>refuse</em> to compute. Each refusal below corresponds to a specific
 * way a representative could otherwise be handed a plausible number with nothing behind it.
 */
class AccumulatorDerivationTest {

  private static final Currency USD = Currency.getInstance("USD");
  private static final Currency EUR = Currency.getInstance("EUR");
  private static final PlanYear YEAR_2026 = new PlanYear(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
  private static final Instant AS_OF = Instant.parse("2026-08-15T02:00:00Z");

  private static Accumulator accumulator(MonetaryAmount allowed, MonetaryAmount used) {
    return new Accumulator(
        AccumulatorType.DEDUCTIBLE, AccumulatorScope.INDIVIDUAL, YEAR_2026, allowed, used, AS_OF);
  }

  private static MonetaryAmount usd(String value) {
    return MonetaryAmount.recorded(new BigDecimal(value), USD);
  }

  @Nested
  @DisplayName("derives")
  class Derives {

    @Test
    @DisplayName("subtracts two recorded same-currency amounts and marks the result DERIVED")
    void bothPresent() {
      MonetaryAmount remaining = accumulator(usd("1500.00"), usd("420.00")).remaining();

      assertThat(remaining.isAvailable()).isTrue();
      assertThat(remaining.amount()).contains(new BigDecimal("1080.00"));
      assertThat(remaining.currency()).contains(USD);
      // The provenance flag is what lets the UI and the audit record say "computed" rather than passing
      // it off as a figure the payer stated.
      assertThat(remaining.provenance()).isEqualTo(Provenance.DERIVED);
      assertThat(remaining.isDerived()).isTrue();
    }

    @Test
    @DisplayName("a fully consumed limit derives a recorded-looking zero that is still marked DERIVED")
    void fullyConsumed() {
      MonetaryAmount remaining = accumulator(usd("1500.00"), usd("1500.00")).remaining();

      assertThat(remaining.amount()).contains(new BigDecimal("0.00"));
      assertThat(remaining.isRecordedZero()).isTrue();
      assertThat(remaining.isDerived()).isTrue();
    }

    @Test
    @DisplayName("an over-applied claim clamps to zero rather than reporting a negative remainder")
    void overApplied() {
      // Over-application is real: a retroactive adjustment can push used past allowed. A negative
      // remainder is not a thing a member can be told, but the clamp must not hide the inputs either —
      // which is why allowed and used stay on the record untouched.
      Accumulator over = accumulator(usd("1500.00"), usd("1750.00"));

      assertThat(over.remaining().amount()).contains(BigDecimal.ZERO);
      assertThat(over.allowed().amount()).contains(new BigDecimal("1500.00"));
      assertThat(over.used().amount()).contains(new BigDecimal("1750.00"));
    }
  }

  @Nested
  @DisplayName("refuses to derive")
  class Refuses {

    @Test
    @DisplayName("allowed recorded but used absent yields unavailable, NEVER the full allowed amount")
    void usedAbsent() {
      // This is the Kowalski fixture and the most dangerous case in the feature. The tempting reading
      // of "no usedMoney" is "nothing consumed", which would report the entire $2,000 deductible as
      // available to a member who may have spent most of it.
      MonetaryAmount remaining = accumulator(usd("2000.00"), MonetaryAmount.notRecorded()).remaining();

      assertThat(remaining.isAvailable()).isFalse();
      assertThat(remaining.amount()).isEmpty();
    }

    @Test
    @DisplayName("used recorded but allowed absent yields unavailable")
    void allowedAbsent() {
      assertThat(accumulator(MonetaryAmount.notRecorded(), usd("420.00")).remaining().isAvailable()).isFalse();
    }

    @Test
    @DisplayName("neither recorded yields unavailable")
    void neitherPresent() {
      assertThat(
              accumulator(MonetaryAmount.notRecorded(), MonetaryAmount.notRecorded()).remaining().isAvailable())
          .isFalse();
    }

    @Test
    @DisplayName("mixed currencies yield unavailable rather than an invented conversion")
    void mixedCurrencies() {
      MonetaryAmount remaining =
          accumulator(usd("1500.00"), MonetaryAmount.recorded(new BigDecimal("420.00"), EUR)).remaining();

      assertThat(remaining.isAvailable()).isFalse();
    }
  }

  @Nested
  @DisplayName("recorded zero is not absence")
  class RecordedZero {

    @Test
    @DisplayName("a recorded zero used amount derives the full allowed limit")
    void zeroUsed() {
      // The distinction that makes the previous test's refusal safe rather than merely cautious: when
      // the payer genuinely states zero consumption, the whole limit IS available and we say so.
      MonetaryAmount remaining = accumulator(usd("2000.00"), usd("0.00")).remaining();

      assertThat(remaining.amount()).contains(new BigDecimal("2000.00"));
      assertThat(remaining.isDerived()).isTrue();
    }

    @Test
    @DisplayName("recorded zero and not-recorded are different values")
    void notEqual() {
      assertThat(usd("0.00")).isNotEqualTo(MonetaryAmount.notRecorded());
      assertThat(usd("0.00").isAvailable()).isTrue();
      assertThat(MonetaryAmount.notRecorded().isRecordedZero()).isFalse();
    }
  }
}
