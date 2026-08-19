import { useState } from 'react';
import { SearchForm } from './features/query-mode/SearchForm';
import { DeterminationResult } from './features/query-mode/DeterminationResult';
import { AgentChat } from './features/agent-mode/AgentChat';
import type { Determination } from './api/types';
import './styles/app.css';

/**
 * Application shell.
 *
 * Two columns: the search form stays visible on the left while the answer occupies the right, so a
 * representative can adjust a date and re-ask without losing the previous context. On narrow screens
 * it collapses to a single column, form first.
 */
type Mode = 'query' | 'agent';

export function App() {
  const [mode, setMode] = useState<Mode>('query');
  const [result, setResult] = useState<Determination | null>(null);
  const [error, setError] = useState<string | null>(null);
  // Held here rather than read back off the response: the response cannot say whether a service was
  // asked about, only whether an answer came back, and those need distinguishing (FR-025).
  const [askedServiceCode, setAskedServiceCode] = useState('');

  return (
    <div className="app">
      <header className="app__header">
        <div>
          <h1 className="app__title">Member Eligibility Search</h1>
          <p className="app__subtitle">
            {mode === 'query'
              ? 'Query Mode — structured coverage lookup'
              : 'Agent Mode — conversational eligibility inquiry'}
          </p>
        </div>
        {/* Conspicuous by intention: nobody should ever be uncertain whether the record on screen
            belongs to a real person. */}
        <span className="badge-synthetic">
          <span aria-hidden="true">⚠</span> Synthetic data
        </span>
      </header>

      {/*
        Both modes reach the same determination engine, so the toggle changes how a question is asked,
        never what the answer is (FR-003). Presented as a tablist rather than two pages so that parity is
        something a representative can check for themselves in a few seconds.
      */}
      <div className="modes" role="tablist" aria-label="Inquiry mode">
        <button
          type="button"
          role="tab"
          aria-selected={mode === 'query'}
          className={`modes__tab ${mode === 'query' ? 'modes__tab--active' : ''}`}
          onClick={() => setMode('query')}
        >
          Query Mode
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={mode === 'agent'}
          className={`modes__tab ${mode === 'agent' ? 'modes__tab--active' : ''}`}
          onClick={() => setMode('agent')}
        >
          Agent Mode
        </button>
      </div>

      {mode === 'agent' ? (
        <div className="layout">
          <AgentChat />
        </div>
      ) : (
      <div className="layout">
        <SearchForm onResult={setResult} onError={setError} onServiceCode={setAskedServiceCode} />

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

          {result ? (
            <DeterminationResult determination={result} askedServiceCode={askedServiceCode} />
          ) : (
            !error && (
              <div className="empty">
                <p>
                  Enter a member ID, or a family name and date of birth, then check eligibility.
                  <br />
                  The determination and the records behind it appear here.
                </p>
              </div>
            )
          )}
        </div>
      </div>
      )}
    </div>
  );
}
