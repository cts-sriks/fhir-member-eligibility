import { useState, type FormEvent } from 'react';
import { asProblemDetail } from '../../api/types';
import type { Determination } from '../../api/types';

interface Props {
  onResult: (d: Determination | null) => void;
  onError: (msg: string | null) => void;
  /** Echoed back so the result can distinguish "not asked" from "asked and unavailable" (FR-025). */
  onServiceCode?: (code: string) => void;
}

/** CPT is the code system the synthetic benefit data uses; the server matches system AND code. */
const CPT_SYSTEM = 'http://www.ama-assn.org/go/cpt';

/**
 * Query Mode search form (T059).
 *
 * The FR-008 sufficiency rule is mirrored here so a representative gets feedback before submitting,
 * but the server enforces it and returns 422 regardless. This copy is a hint, never the gate — the
 * authoritative rule lives in MemberSearch.isSufficient() so both modes share one definition.
 */
export function SearchForm({ onResult, onError, onServiceCode }: Props) {
  const [memberId, setMemberId] = useState('');
  const [familyName, setFamilyName] = useState('');
  const [birthDate, setBirthDate] = useState('');
  const [serviceDate, setServiceDate] = useState(new Date().toISOString().slice(0, 10));
  const [serviceCode, setServiceCode] = useState('');
  const [token, setToken] = useState('');
  const [busy, setBusy] = useState(false);

  const sufficient = memberId.trim() !== '' || (familyName.trim() !== '' && birthDate !== '');

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    onError(null);
    onResult(null);
    onServiceCode?.(serviceCode.trim());
    try {
      // The header is sent only when a token was entered. The backend's dev "noauth" profile requires
      // none; sending "Bearer " with nothing after it would be a malformed credential and get rejected,
      // which reads as an auth failure rather than as the absence of auth.
      const headers: Record<string, string> = { 'Content-Type': 'application/json' };
      if (token.trim() !== '') {
        headers.Authorization = 'Bearer ' + token.trim();
      }

      const res = await fetch('/api/v1/eligibility/search', {
        method: 'POST',
        headers,
        body: JSON.stringify({
          memberId: memberId.trim() || null,
          familyName: familyName.trim() || null,
          birthDate: birthDate || null,
          serviceDate,
          // Omitted entirely when blank. Sending an empty code would ask a benefit question the
          // representative did not ask, and the answer would then need explaining.
          serviceCode:
            serviceCode.trim() === ''
              ? null
              : { system: CPT_SYSTEM, code: serviceCode.trim(), display: null },
        }),
      });

      if (!res.ok) {
        // Narrowed rather than cast: a gateway can substitute its own error body, and reading through
        // an assumed shape is how a failure becomes "undefined undefined" on screen.
        const problem = asProblemDetail(await res.json().catch(() => null));
        // The server's reason is surfaced verbatim. An eligibility failure must never be smoothed into
        // a generic message: "source unavailable" and "not authorized" mean entirely different things
        // to the representative, and to the member waiting on the phone.
        const missing = problem.missingCriteria?.length
          ? 'Missing: ' + problem.missingCriteria.join(', ')
          : undefined;
        onError([String(res.status), problem.title, problem.detail, missing].filter(Boolean).join(' — '));
        return;
      }

      onResult((await res.json()) as Determination);
    } catch (err) {
      onError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form
      className="card"
      onSubmit={(e) => {
        void submit(e);
      }}
    >
      <h2 className="card__title">Find a member</h2>

      <label className="field">
        <span className="field__label">Member ID</span>
        <input
          className="field__input field__input--code"
          value={memberId}
          onChange={(e) => setMemberId(e.target.value)}
          placeholder="M10023481"
          autoComplete="off"
          spellCheck={false}
        />
      </label>

      <div className="divider-or">or</div>

      <label className="field">
        <span className="field__label">Family name</span>
        <input
          className="field__input"
          value={familyName}
          onChange={(e) => setFamilyName(e.target.value)}
          placeholder="Delgado"
          autoComplete="off"
        />
      </label>

      <label className="field">
        <span className="field__label">Date of birth</span>
        <input
          className="field__input field__input--code"
          type="date"
          value={birthDate}
          onChange={(e) => setBirthDate(e.target.value)}
        />
      </label>

      <label className="field">
        <span className="field__label">Service date</span>
        <input
          className="field__input field__input--code"
          type="date"
          value={serviceDate}
          onChange={(e) => setServiceDate(e.target.value)}
          required
        />
        <span className="field__hint">The date coverage is evaluated against.</span>
      </label>

      <label className="field">
        <span className="field__label">
          Service code <span className="field__optional">optional</span>
        </span>
        <input
          className="field__input field__input--code"
          value={serviceCode}
          onChange={(e) => setServiceCode(e.target.value)}
          placeholder="70551"
          autoComplete="off"
          spellCheck={false}
        />
        <span className="field__hint">
          A CPT code. Adds benefit detail — copay, coinsurance, and balances — on top of coverage status.
        </span>
      </label>

      <label className="field">
        <span className="field__label">
          Bearer token <span className="field__optional">optional</span>
        </span>
        <input
          className="field__input field__input--code"
          value={token}
          onChange={(e) => setToken(e.target.value)}
          placeholder="leave blank when the backend runs with auth disabled"
          autoComplete="off"
          spellCheck={false}
        />
        <span className="field__hint">
          Local development only. Leave blank unless the backend was started with -RequireAuth, in which
          case mint one with mint-dev-token.ps1.
        </span>
      </label>

      {!sufficient && (
        <div className="notice">
          <span className="notice__glyph" aria-hidden="true">
            i
          </span>
          <span>
            Enter a member ID, or a family name together with a date of birth. A surname alone cannot
            identify a member.
          </span>
        </div>
      )}

      <button className="btn" type="submit" disabled={busy || !sufficient}>
        {busy ? 'Searching…' : 'Check eligibility'}
      </button>
    </form>
  );
}
