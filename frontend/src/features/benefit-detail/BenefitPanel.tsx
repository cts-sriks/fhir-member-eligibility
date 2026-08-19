import type { Accumulator, Benefit, CoveredStatus, Trilean } from '../../api/types';
import { MonetaryAmountView } from './MonetaryAmountView';

/**
 * Benefit detail for one service (T125).
 *
 * Three presentation rules, each one a way a representative could otherwise misquote a member:
 *
 * 1. **Nothing here means "we do not know", never "no".** The panel is not rendered at all when the
 *    server returned no benefit line, and the caller shows a distinct "detail unavailable" note instead
 *    (FR-025). An empty panel with dashes in it would read as a denial.
 * 2. **Network affiliation is stated prominently, not as a footnote.** In-network and out-of-network
 *    amounts differ by multiples, and a figure quoted without its network is a figure quoted wrongly
 *    (FR-022).
 * 3. **A balance is shown with its own as-of time.** Accumulators are computed overnight, so a
 *    deductible does not include today's claims. The coverage as-of time is not the balance as-of time
 *    and this panel does not let them share one label (FR-023).
 */

const COVERED_LABEL: Record<CoveredStatus, { text: string; variant: string; note: string }> = {
  COVERED: {
    text: 'Covered',
    variant: 'ok',
    note: 'The plan includes this service. The terms below apply.',
  },
  NOT_COVERED: {
    text: 'Not covered',
    variant: 'stop',
    // A definite answer, and worth saying so explicitly — this is the one case where the member can be
    // told "no" rather than "let me find out".
    note: 'The plan explicitly excludes this service. This is a definite answer from the plan.',
  },
  UNDETERMINED: {
    text: 'Undetermined',
    variant: 'info',
    note: 'The plan record does not state whether this service is covered.',
  },
};

const PRIOR_AUTH: Record<Trilean, string> = {
  YES: 'Required',
  NO: 'Not required',
  // Never "not required". The payer did not say, and sending a member to a procedure without an
  // authorization they need is the costly direction of this error.
  UNKNOWN: 'Not stated by the plan',
};

const ACCUMULATOR_LABEL: Record<Accumulator['type'], string> = {
  DEDUCTIBLE: 'Deductible',
  OUT_OF_POCKET_MAX: 'Out-of-pocket maximum',
};

function NetworkPill({ network }: { network: string }) {
  const known = network === 'IN_NETWORK' || network === 'OUT_OF_NETWORK';
  const label = known
    ? network.replace(/_/g, '-').toLowerCase()
    : 'network not stated';

  return (
    <span className={`pill pill--net-${known ? network.toLowerCase() : 'unknown'}`}>
      {label}
      {!known && (
        <span className="sr-only">
          {' '}
          — the plan record does not say whether these amounts are in-network or out-of-network
        </span>
      )}
    </span>
  );
}

export function BenefitPanel({
  benefits,
  accumulators,
}: {
  benefits: Benefit[];
  accumulators: Accumulator[];
}) {
  if (benefits.length === 0) {
    return null;
  }

  return (
    <>
      {benefits.map((b) => {
        const status = COVERED_LABEL[b.covered];
        return (
          <section className={`card benefit benefit--${status.variant}`} key={b.coverageId + b.serviceCode}>
            <h3 className="card__title">
              {b.serviceDisplay ?? 'Service'}{' '}
              <span className="benefit__code">{b.serviceCode}</span>
            </h3>

            <div className="benefit__head">
              <span className={`pill pill--${status.variant}`}>{status.text}</span>
              <NetworkPill network={b.network} />
            </div>
            <p className="outcome__detail">{status.note}</p>

            {/* Terms are suppressed for an exclusion: quoting a copay under a service the plan does not
                cover invites the member to book it. */}
            {b.covered !== 'NOT_COVERED' && (
              <dl className="terms">
                <div className="terms__row">
                  <dt>Copay</dt>
                  <dd>
                    <MonetaryAmountView amount={b.copay} />
                  </dd>
                </div>
                <div className="terms__row">
                  <dt>Coinsurance</dt>
                  <dd>
                    {b.coinsuranceRatePercent === null ? (
                      // Not "0%". A zero rate means the plan pays everything, which is a promise.
                      <span className="money money--unavailable">not available</span>
                    ) : (
                      <span className="money">{b.coinsuranceRatePercent}%</span>
                    )}
                  </dd>
                </div>
                <div className="terms__row">
                  <dt>Prior authorization</dt>
                  <dd>
                    <span
                      className={
                        b.priorAuthorizationRequired === 'UNKNOWN' ? 'money money--unavailable' : 'money'
                      }
                    >
                      {PRIOR_AUTH[b.priorAuthorizationRequired]}
                    </span>
                  </dd>
                </div>
              </dl>
            )}

            <p className="benefit__asof">
              Benefit terms as of {new Date(b.asOf).toLocaleString()}
            </p>
          </section>
        );
      })}

      {accumulators.length > 0 && (
        <section className="card">
          <h3 className="card__title">Balances</h3>
          <div className="table-wrap">
            <table className="table">
              <caption className="sr-only">
                Plan balances. Remaining is computed from allowed minus used, both of which are shown.
              </caption>
              <thead>
                <tr>
                  <th scope="col">Limit</th>
                  <th scope="col">Scope</th>
                  <th scope="col">Plan year</th>
                  <th scope="col">Allowed</th>
                  <th scope="col">Used</th>
                  <th scope="col">Remaining</th>
                </tr>
              </thead>
              <tbody>
                {accumulators.map((a) => (
                  <tr key={a.type + a.scope + a.planYearStart}>
                    <td>{ACCUMULATOR_LABEL[a.type]}</td>
                    <td>{a.scope.toLowerCase()}</td>
                    <td className="num">
                      {a.planYearStart} – {a.planYearEnd}
                    </td>
                    {/* Allowed and used sit in the same row as remaining, deliberately. The derivation is
                        permitted only on the condition that its inputs are visible beside it. */}
                    <td className="num">
                      <MonetaryAmountView amount={a.allowed} />
                    </td>
                    <td className="num">
                      <MonetaryAmountView amount={a.used} />
                    </td>
                    <td className="num">
                      <MonetaryAmountView amount={a.remaining} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <p className="benefit__asof">
            Balances as of{' '}
            {new Date(accumulators[0]!.asOf).toLocaleString()} — computed overnight, so today’s claims
            may not be included.
          </p>
        </section>
      )}
    </>
  );
}

/**
 * The note shown when a service was asked about but no benefit line came back.
 *
 * Separate from the panel because it is a different statement. The panel says what the plan pays; this
 * says we do not know what the plan pays — and it must not be mistaken for the plan saying no.
 */
export function BenefitUnavailableNote({ serviceCode }: { serviceCode: string }) {
  return (
    <div className="notice">
      <span className="notice__glyph" aria-hidden="true">
        i
      </span>
      <span>
        No benefit information is on record for <strong>{serviceCode}</strong> under this coverage.{' '}
        <strong>This is not a denial</strong> — the plan may well cover it. Coverage status above is
        unaffected.
      </span>
    </div>
  );
}
