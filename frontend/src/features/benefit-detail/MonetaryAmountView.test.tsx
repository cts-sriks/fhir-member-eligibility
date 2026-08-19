import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { BenefitPanel, BenefitUnavailableNote } from './BenefitPanel';
import { MonetaryAmountView } from './MonetaryAmountView';
import type { Accumulator, Benefit, MonetaryAmount } from '../../api/types';

/**
 * The FR-024 rendering rule (T114).
 *
 * An unavailable amount must render as the words "not available" and must never render as `0`, `$0.00`,
 * a dash, or an empty cell. The assertions below are written as prohibitions rather than as a check on
 * the happy path, because every one of the forbidden renderings is what a reasonable developer would
 * reach for — `?? 0`, `|| '—'`, `{amount}` on an undefined — and each one tells a member a service is
 * free when nobody knows its price.
 */

const usd = (value: string, provenance: 'RECORDED' | 'DERIVED' = 'RECORDED'): MonetaryAmount => ({
  available: true,
  amount: value,
  currency: 'USD',
  provenance,
});

const unavailable: MonetaryAmount = { available: false };

/**
 * Strip grouping separators before asserting on a figure.
 *
 * Intl.NumberFormat uses the *system* locale, so grouping is a comma here, a period in de-DE, and a thin
 * space in fr-FR. Asserting on "$1,500.00" would make these tests pass or fail based on the machine they
 * run on rather than on the component. Stripping separators keeps the assertion about the digits.
 *
 * Note this deliberately does NOT strip the decimal point — ".0000" versus ".00" is the storage-scale
 * regression these tests exist to catch. Nor a plain ASCII space: that is not a grouping separator in
 * any locale, and stripping it turned "not available" into "notavailable", breaking an assertion that
 * had nothing to do with number formatting.
 */
const GROUPING_SEPARATORS = new Set([0x2c, 0xa0, 0x202f, 0x2009]);

const digits = (text: string | null | undefined) =>
  // charCodeAt, not codePointAt: the latter is typed `number | undefined`, and the `?? 0` needed to
  // narrow it trips the project's own FR-024 lint rule banning that idiom. The rule is deliberately
  // absolute, so the code bends rather than the rule — and charCodeAt needs no default at all.
  [...(text ?? '')].filter((c) => !GROUPING_SEPARATORS.has(c.charCodeAt(0))).join('');

describe('MonetaryAmountView', () => {
  it('renders an unavailable amount as words', () => {
    render(<MonetaryAmountView amount={unavailable} />);
    expect(screen.getByText('not available')).toBeInTheDocument();
  });

  it.each(['0', '0.00', '$0', '$0.00', '—', '-', 'USD 0.00'])(
    'never renders an unavailable amount as %s',
    (forbidden) => {
      const { container } = render(<MonetaryAmountView amount={unavailable} />);
      expect(container.textContent).not.toContain(forbidden);
    },
  );

  it('renders a recorded zero as a figure, because genuinely free is a different claim', () => {
    const { container } = render(<MonetaryAmountView amount={usd('0.00')} />);
    expect(container.textContent).toContain('0.00');
    expect(container.textContent).not.toContain('not available');
  });

  it('renders at the currency minor unit, not the storage scale', () => {
    // The source column is decimal(19,4), so the API sends "40.0000". Correct data, wrong presentation:
    // "USD 40.0000" read aloud sounds like a guess.
    const { container } = render(<MonetaryAmountView amount={usd('40.0000')} />);
    expect(container.textContent).toContain('40.00');
    expect(container.textContent).not.toContain('40.0000');
  });

  it('keeps the figure visible when the currency code is unrecognised', () => {
    // Intl throws on an unknown code. An empty cell would read as zero, so the raw value survives.
    const { container } = render(
      <MonetaryAmountView amount={{ available: true, amount: '40.00', currency: 'XYZ', provenance: 'RECORDED' }} />,
    );
    expect(container.textContent).toContain('40.00');
  });

  it('does not render NaN for an unparseable amount', () => {
    const { container } = render(
      <MonetaryAmountView amount={{ available: true, amount: 'oops', currency: 'USD', provenance: 'RECORDED' }} />,
    );
    expect(container.textContent).not.toContain('NaN');
    expect(container.textContent).toContain('oops');
  });

  it('badges a derived amount so it cannot be mistaken for a recorded one', () => {
    const { container } = render(<MonetaryAmountView amount={usd('1080.00', 'DERIVED')} />);
    expect(digits(container.textContent)).toContain('1080.00');
    expect(container.querySelector('.money__derived')).not.toBeNull();
  });

  it('does not badge a recorded amount', () => {
    const { container } = render(<MonetaryAmountView amount={usd('40.00')} />);
    expect(container.querySelector('.money__derived')).toBeNull();
  });
});

const benefit = (overrides: Partial<Benefit> = {}): Benefit => ({
  coverageId: 'cov-delgado-active',
  serviceSystem: 'http://www.ama-assn.org/go/cpt',
  serviceCode: '70551',
  serviceDisplay: 'MRI brain',
  covered: 'COVERED',
  network: 'IN_NETWORK',
  copay: usd('40.00'),
  coinsuranceRatePercent: '20',
  priorAuthorizationRequired: 'YES',
  asOf: '2026-08-15T02:00:00Z',
  ...overrides,
});

const accumulator = (overrides: Partial<Accumulator> = {}): Accumulator => ({
  type: 'DEDUCTIBLE',
  scope: 'INDIVIDUAL',
  planYearStart: '2026-01-01',
  planYearEnd: '2026-12-31',
  allowed: usd('1500.00'),
  used: usd('420.00'),
  remaining: usd('1080.00', 'DERIVED'),
  asOf: '2026-08-15T02:00:00Z',
  ...overrides,
});

describe('BenefitPanel', () => {
  it('shows a derived remainder alongside both of its inputs', () => {
    const { container } = render(
      <BenefitPanel benefits={[benefit()]} accumulators={[accumulator()]} />,
    );

    // All three in the same row. The derivation is permitted only on this condition.
    const row = digits(container.querySelector('tbody tr')?.textContent);
    expect(row).toContain('1500.00');
    expect(row).toContain('420.00');
    expect(row).toContain('1080.00');
    // Storage scale must not leak through to the representative.
    expect(row).not.toContain('.0000');
  });

  it('renders an unavailable remainder as words, not as the full allowed amount', () => {
    const { container } = render(
      <BenefitPanel
        benefits={[benefit()]}
        accumulators={[
          accumulator({ allowed: usd('2000.00'), used: unavailable, remaining: unavailable }),
        ]}
      />,
    );

    const row = digits(container.querySelector('tbody tr')?.textContent);
    // The dangerous misreading would show 2000.00 twice — once as allowed, once as remaining.
    expect(row.match(/2000\.00/g)).toHaveLength(1);
    expect(row).toContain('not available');
  });

  it('renders an absent coinsurance rate as unavailable, not 0%', () => {
    const { container } = render(
      <BenefitPanel benefits={[benefit({ coinsuranceRatePercent: null })]} accumulators={[]} />,
    );
    expect(container.textContent).not.toContain('0%');
    expect(container.textContent).toContain('not available');
  });

  it('never renders an unstated prior-authorization requirement as "not required"', () => {
    const { container } = render(
      <BenefitPanel benefits={[benefit({ priorAuthorizationRequired: 'UNKNOWN' })]} accumulators={[]} />,
    );
    expect(container.textContent).not.toContain('Not required');
    expect(container.textContent).toContain('Not stated by the plan');
  });

  it('suppresses cost terms for an excluded service', () => {
    const { container } = render(
      <BenefitPanel
        benefits={[benefit({ covered: 'NOT_COVERED', copay: usd('40.00') })]}
        accumulators={[]}
      />,
    );

    expect(container.textContent).toContain('Not covered');
    // Quoting a copay under an excluded service invites the member to book it.
    expect(container.textContent).not.toContain('40.00');
  });

  it('states the network affiliation alongside the amounts', () => {
    const { container } = render(
      <BenefitPanel benefits={[benefit({ network: 'OUT_OF_NETWORK' })]} accumulators={[]} />,
    );
    expect(container.textContent).toContain('out-of-network');
  });

  it('marks an unstated network rather than implying in-network', () => {
    const { container } = render(
      <BenefitPanel benefits={[benefit({ network: 'UNKNOWN' })]} accumulators={[]} />,
    );

    const pill = container.querySelector('[class*="pill--net-"]');
    expect(pill?.className).toContain('pill--net-unknown');
    // Asserted on the pill's own class and its visible label, not on container.textContent: the
    // screen-reader explanation legitimately contains the phrase "in-network or out-of-network", and a
    // whole-document substring check would fail on the very text that makes the state accessible.
    expect(pill?.firstChild?.textContent).toBe('network not stated');
    expect(pill?.className).not.toContain('pill--net-in_network');
  });

  it('renders nothing when there is no benefit line', () => {
    const { container } = render(<BenefitPanel benefits={[]} accumulators={[]} />);
    expect(container).toBeEmptyDOMElement();
  });
});

describe('BenefitUnavailableNote', () => {
  it('says explicitly that unavailable detail is not a denial', () => {
    const { container } = render(<BenefitUnavailableNote serviceCode="70551" />);

    // The FR-025 distinction, in the one place a representative will read it.
    expect(container.textContent).toContain('not a denial');
    expect(container.textContent).toContain('70551');
    expect(container.textContent).not.toContain('not covered');
  });
});
