import { useState, type FormEvent } from 'react';
import { asProblemDetail } from '../../api/types';
import type { Inquiry, TerminalStatus } from '../../api/types';
import { Citations } from './Citations';

/**
 * Agent Mode chat surface (T088).
 *
 * <p>The design problem here is not the chat transcript; it is making the *terminal status* impossible to
 * miss. An agent answer is prose, and prose all looks equally confident — so a refusal, an abstention and
 * a real determination would render identically if the status were not given its own treatment. Each
 * status therefore gets a distinct headline, glyph and tint, exactly as the six Query Mode outcomes do.
 *
 * <p>`ABSTAINED` in particular is deliberately neutral rather than red: the agent judged the data
 * insufficient and declined to answer, which is correct behaviour, not a failure. Colouring it as an
 * error would train representatives to retry until they got a confident-looking answer.
 */

interface StatusStyle {
  headline: string;
  variant: 'ok' | 'stop' | 'warn' | 'info';
  glyph: string;
  note?: string;
}

const STATUS: Record<TerminalStatus, StatusStyle> = {
  COMPLETED: { headline: 'Answered', variant: 'ok', glyph: '✓' },
  ABSTAINED: {
    headline: 'No answer given',
    variant: 'info',
    glyph: '–',
    note: 'The agent judged the available records insufficient to answer. This is not a coverage decision.',
  },
  REFUSED: {
    headline: 'Declined',
    variant: 'warn',
    glyph: '⊘',
    note: 'The model service declined this request. Nothing about the member was determined.',
  },
  BUDGET_EXCEEDED: {
    headline: 'Stopped — budget reached',
    variant: 'warn',
    glyph: '⏱',
    note: 'The inquiry hit its limit and was stopped rather than truncated. Any partial reasoning is discarded.',
  },
  SOURCE_UNAVAILABLE: {
    headline: 'Source unavailable',
    variant: 'stop',
    glyph: '!',
    note: 'The eligibility source could not be reached. This says nothing about the member’s coverage.',
  },
  UNAUTHORIZED: {
    headline: 'Not authorized',
    variant: 'stop',
    glyph: '⦸',
    note: 'This member is outside your payer scope. This is about your permissions, not their coverage.',
  },
  FAILED: {
    headline: 'Inquiry failed',
    variant: 'stop',
    glyph: '✕',
    note: 'Something went wrong. No determination was made.',
  },
};

export function AgentChat() {
  const [question, setQuestion] = useState('');
  const [inquiry, setInquiry] = useState<Inquiry | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (question.trim() === '') return;

    setBusy(true);
    setError(null);
    setInquiry(null);
    try {
      const res = await fetch('/api/v1/eligibility/inquiries', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ question: question.trim() }),
      });

      if (!res.ok) {
        const problem = asProblemDetail(await res.json().catch(() => null));
        // Surfaced verbatim. "Budget exceeded" and "source unavailable" mean entirely different things
        // to the representative, and smoothing them into one message loses that.
        setError([String(res.status), problem.title, problem.detail].filter(Boolean).join(' — '));
        return;
      }

      setInquiry((await res.json()) as Inquiry);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusy(false);
    }
  }

  const style = inquiry ? STATUS[inquiry.status] : null;

  return (
    <>
      <form
        className="card"
        onSubmit={(e) => {
          void submit(e);
        }}
      >
        <h2 className="card__title">Ask about a member</h2>

        <label className="field">
          <span className="field__label">Question</span>
          <textarea
            className="field__input field__textarea"
            value={question}
            onChange={(e) => setQuestion(e.target.value)}
            placeholder="Is member M10023481 covered on 18 August 2026?"
            rows={4}
            spellCheck={false}
          />
          <span className="field__hint">
            Ask in your own words. The agent resolves the member, checks coverage, and cites the records it
            used — it will ask you to choose if several members match.
          </span>
        </label>

        <button className="btn" type="submit" disabled={busy || question.trim() === ''}>
          {busy ? 'Thinking…' : 'Ask'}
        </button>
      </form>

      <div>
        {error && (
          <div className="notice notice--error" role="alert">
            <span className="notice__glyph" aria-hidden="true">
              !
            </span>
            <span>
              <strong>Request failed.</strong> {error}
            </span>
          </div>
        )}

        {inquiry && style && (
          <section aria-live="polite">
            <div className={`outcome outcome--${style.variant}`}>
              <div className="outcome__glyph" aria-hidden="true">
                <span className="outcome__mark">{style.glyph}</span>
              </div>
              <div>
                <h2 className="outcome__headline">{style.headline}</h2>
                {style.note && <p className="outcome__detail">{style.note}</p>}
                {inquiry.refusalCategory && (
                  <p className="outcome__detail">Category: {inquiry.refusalCategory}</p>
                )}
              </div>
            </div>

            {inquiry.answer && <div className="answer">{inquiry.answer}</div>}

            <Citations references={inquiry.references} />

            <div className="meta">
              <span>
                <span className="meta__label">Turns</span>{' '}
                <span className="meta__value">{inquiry.turns.length}</span>
              </span>
              <span>
                <span className="meta__label">Tokens</span>{' '}
                <span className="meta__value">{inquiry.totalTokens.toLocaleString()}</span>
              </span>
              <span>
                {/* Visible because a zero here across repeated questions means the prompt cache has
                    silently stopped working, and the only other symptom is the bill. */}
                <span className="meta__label">From cache</span>{' '}
                <span className="meta__value">{inquiry.cacheReadTokens.toLocaleString()}</span>
              </span>
              <span>
                <span className="meta__label">Inquiry</span>{' '}
                <span className="meta__value">{inquiry.inquiryId.slice(0, 8)}</span>
              </span>
            </div>

            <p className="disclaimer">{inquiry.informationalDisclaimer}</p>
          </section>
        )}

        {!inquiry && !error && (
          <div className="empty">
            <p>
              Ask an eligibility question in plain language.
              <br />
              The answer, and the records behind it, appear here.
            </p>
          </div>
        )}
      </div>
    </>
  );
}
