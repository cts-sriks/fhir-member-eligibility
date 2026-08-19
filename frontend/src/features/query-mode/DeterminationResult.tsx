import { BenefitPanel, BenefitUnavailableNote } from '../benefit-detail/BenefitPanel';
import type { Determination, Outcome } from '../../api/types';

/**
 * Renders a determination (T060).
 *
 * Each of the six outcomes is distinguished four ways — glyph, headline, border weight, and tint — so
 * the screen still reads correctly with colour removed entirely. That is not decoration: colour-only
 * status would misread when printed, screenshotted into a ticket, or viewed by the roughly 1 in 12 men
 * with a colour vision deficiency.
 *
 * The distinction that matters most: NO_MEMBER_MATCH must never read like "not covered". It is
 * deliberately neutral, not red, because it says nothing about anyone's coverage — and a red banner
 * would be understood as a denial.
 */
interface OutcomeStyle {
  headline: string;
  /** Spoken status for assistive tech and for anyone who cannot use the tint. */
  spoken: string;
  glyph: string;
  variant: 'ok' | 'stop' | 'warn' | 'info';
  detail: string;
}

const OUTCOME: Record<Outcome, OutcomeStyle> = {
  COVERAGE_ACTIVE: {
    headline: 'Covered',
    spoken: 'Covered.',
    glyph: '✓',
    variant: 'ok',
    detail: 'Coverage is active on the date evaluated.',
  },
  COVERAGE_INACTIVE: {
    headline: 'Not covered on this date',
    spoken: 'Not covered on this date.',
    glyph: '✕',
    variant: 'stop',
    detail:
      'A coverage record exists but is not in force on the date evaluated. The period is shown below, so you can explain why.',
  },
  NO_COVERAGE_ON_RECORD: {
    headline: 'No coverage on record',
    spoken: 'No coverage on record.',
    glyph: '⦸',
    variant: 'stop',
    detail: 'This member exists, but no coverage record is on file for them.',
  },
  NO_MEMBER_MATCH: {
    headline: 'No member matched',
    spoken: 'No member matched. This is not a coverage decision.',
    glyph: '?',
    variant: 'info',
    detail:
      'No member matched these criteria. This says nothing about anyone’s coverage — check the spelling, the date of birth, or the member ID.',
  },
  MULTIPLE_MEMBER_MATCH: {
    headline: 'Several members matched',
    spoken: 'Several members matched. Selection required.',
    glyph: '⋮',
    variant: 'warn',
    detail: 'Select which member you mean. No coverage detail is shown until you do.',
  },
  INDETERMINATE: {
    headline: 'Could not determine',
    spoken: 'Could not determine.',
    glyph: '–',
    variant: 'info',
    detail: 'The available records could not support an answer.',
  },
};

export function DeterminationResult({
  determination: d,
  askedServiceCode,
}: {
  determination: Determination;
  /** The service code submitted, if any. Needed to tell "not asked" from "asked and unavailable". */
  askedServiceCode?: string | undefined;
}) {
  const o = OUTCOME[d.outcome];

  // Three distinguishable states, and only the middle one is a judgement about the plan:
  //   asked + benefits  -> show the terms
  //   asked + none      -> say the detail is unavailable, explicitly not a denial (FR-025)
  //   not asked         -> say nothing at all
  const askedButUnavailable =
    askedServiceCode !== undefined &&
    askedServiceCode !== '' &&
    d.outcome === 'COVERAGE_ACTIVE' &&
    d.benefits.length === 0;

  return (
    <section aria-live="polite">
      <div className={`outcome outcome--${o.variant}`}>
        <div className="outcome__glyph" aria-hidden="true">
          <span className="outcome__mark">{o.glyph}</span>
        </div>
        <div>
          <h2 className="outcome__headline">
            {o.headline}
            {/* Carries the status in words for assistive tech, independent of the tint. */}
            <span className="sr-only"> — {o.spoken}</span>
          </h2>
          <p className="outcome__detail">{o.detail}</p>
          {d.unavailableReason && <p className="outcome__detail">Missing: {d.unavailableReason}</p>}
        </div>
      </div>

      <div className="meta">
        <span>
          <span className="meta__label">Evaluated for</span>{' '}
          <span className="meta__value">{d.evaluatedDate}</span>
        </span>
        <span>
          <span className="meta__label">Data as of</span>{' '}
          <span className="meta__value">{new Date(d.coverageAsOf).toLocaleString()}</span>
        </span>
        <span>
          <span className="meta__label">Inquiry</span>{' '}
          <span className="meta__value">{d.inquiryId.slice(0, 8)}</span>
        </span>
      </div>

      {d.matchedMembers.length > 1 && (
        <ul className="candidates">
          {d.matchedMembers.map((m) => (
            <li className="candidate" key={m.memberId ?? m.familyName + m.birthDate}>
              <span className="candidate__name">
                {[m.givenName, m.familyName].filter(Boolean).join(' ')}
              </span>
              <span className="candidate__facts">
                born {m.birthDate} · {m.memberId ?? 'no member ID'}
              </span>
            </li>
          ))}
        </ul>
      )}

      {d.coverages.length > 0 && (
        <div className="table-wrap">
          <table className="table">
            <caption className="sr-only">Coverage records, ordered with the primary first</caption>
            <thead>
              <tr>
                <th scope="col">Plan</th>
                <th scope="col">Status</th>
                <th scope="col">From</th>
                <th scope="col">To</th>
                <th scope="col">Network</th>
                <th scope="col">Order</th>
              </tr>
            </thead>
            <tbody>
              {d.coverages.map((c) => (
                <tr key={c.coverageId}>
                  <td>
                    {c.planName}
                    {c.groupNumber && <div className="candidate__facts">group {c.groupNumber}</div>}
                  </td>
                  <td>{c.status}</td>
                  <td className="num">{c.periodStart}</td>
                  <td className="num">
                    {/* An absent end date is open-ended, not expired. Set as a word rather than left
                        blank, because a blank cell could be read either way. */}
                    {c.periodEnd ?? <span className="pill pill--openended">open-ended</span>}
                  </td>
                  <td>{c.network.replace(/_/g, ' ').toLowerCase()}</td>
                  <td>
                    {c.precedence === 1 ? (
                      <span className="pill pill--primary">primary</span>
                    ) : (
                      <span className="pill">secondary · {c.precedence}</span>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      <BenefitPanel benefits={d.benefits} accumulators={d.accumulators} />
      {askedButUnavailable && <BenefitUnavailableNote serviceCode={askedServiceCode} />}

      <details className="sources">
        <summary>Source records ({d.references.length})</summary>
        <ul className="sources__list">
          {d.references.map((r) => (
            <li key={r.resourceId}>
              {r.resourceType} · {r.resourceId} · {new Date(r.retrievedAt).toLocaleTimeString()}
            </li>
          ))}
        </ul>
      </details>

      <p className="disclaimer">{d.informationalDisclaimer}</p>
    </section>
  );
}
