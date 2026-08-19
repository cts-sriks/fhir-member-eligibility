import type { MonetaryAmount } from '../../api/types';

/**
 * Render an amount at its currency's minor unit.
 *
 * The API sends a decimal *string* rather than a number, deliberately: a float round-trip silently
 * corrupts a currency value the payer is held to. That string carries the storage scale, so a
 * `decimal(19,4)` column arrives as `"40.0000"` — correct data, wrong presentation. A representative
 * reading "USD 40.0000" aloud sounds like they are guessing.
 *
 * Scale is a display concern, so it is fixed here rather than by narrowing the column or rounding on the
 * server. The full-precision value stays in the API response and in the audit record, which is what a
 * later dispute is settled from — this only changes what is shown.
 *
 * Parsing to a number is safe *at this point and only here*: it happens after all arithmetic (the
 * remainder was derived server-side in BigDecimal), purely to hand a value to the formatter. No computed
 * figure is ever produced from it.
 */
function format(amount: string | undefined, currency: string | undefined): string {
  if (amount === undefined) return '';
  if (currency === undefined) return amount;

  const value = Number(amount);
  if (!Number.isFinite(value)) {
    // Unparseable: show the raw string rather than "NaN" or nothing. Never invent a figure.
    return `${currency} ${amount}`;
  }

  try {
    return new Intl.NumberFormat(undefined, { style: 'currency', currency }).format(value);
  } catch {
    // Intl throws on a currency code it does not recognise. Falling back keeps the figure visible and
    // still labelled, which beats an empty cell that could be read as zero (FR-024).
    return `${currency} ${amount}`;
  }
}

/**
 * The single place the FR-024 rendering rule lives.
 *
 * An amount the source does not record is set as italic words — "not available" — and never as a
 * numeral, a dash, a blank, or 0. A dash reads as zero to a representative skimming a column, and
 * telling a member a service is free when nobody knows the price is precisely the failure this whole
 * type system exists to prevent. A recorded zero genuinely is free, so the two must look different.
 *
 * A DERIVED figure is badged, because it must always be displayed alongside the inputs it came from.
 * An unbadged derived amount is indistinguishable from one read straight off the source record.
 */
export function MonetaryAmountView({ amount, label }: { amount: MonetaryAmount; label?: string }) {
  if (!amount.available) {
    return (
      <span
        className="money money--unavailable"
        title="The source of record holds no figure for this. It is not zero."
      >
        not available
      </span>
    );
  }

  const formatted = format(amount.amount, amount.currency);

  return (
    <span className="money">
      {formatted}
      {amount.provenance === 'DERIVED' && (
        <>
          <span
            className="money__derived"
            title="Computed from the recorded allowed and used amounts shown alongside it."
            aria-hidden="true"
          >
            calc
          </span>
          <span className="sr-only"> (computed from the recorded amounts shown alongside)</span>
        </>
      )}
      {label && <span className="candidate__facts"> {label}</span>}
    </span>
  );
}
