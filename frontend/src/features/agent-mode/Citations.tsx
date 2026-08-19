import type { SourceRecordRef } from '../../api/types';

/**
 * The records behind an agent's answer (T089).
 *
 * Shown expanded by default, not tucked behind a disclosure. SC-007 requires every stated determination
 * to be supported by a cited record, and a citation a representative has to go looking for does not do
 * that job — the point is that they can see at a glance whether the answer rests on anything.
 *
 * An answer with no citations is called out explicitly rather than rendered as an empty list. Blank space
 * reads as "nothing to show here"; the sentence reads as "this answer cites nothing", which is what a
 * representative needs to notice before repeating it to a member.
 */
export function Citations({ references }: { references: SourceRecordRef[] }) {
  if (references.length === 0) {
    return (
      <div className="notice">
        <span className="notice__glyph" aria-hidden="true">
          i
        </span>
        <span>
          <strong>No source records cited.</strong> This answer is not supported by a retrieved record —
          treat it as conversational, not as a coverage determination.
        </span>
      </div>
    );
  }

  return (
    <section className="citations">
      <h4 className="citations__title">
        Sources <span className="citations__count">{references.length}</span>
      </h4>
      <ul className="citations__list">
        {references.map((r) => (
          <li className="citations__item" key={`${r.resourceType}:${r.resourceId}`}>
            <span className={`pill pill--src-${r.resourceType.toLowerCase()}`}>
              {r.resourceType.replace(/_/g, ' ').toLowerCase()}
            </span>
            <code className="citations__id">{r.resourceId}</code>
            <span className="citations__time">{new Date(r.retrievedAt).toLocaleTimeString()}</span>
          </li>
        ))}
      </ul>
    </section>
  );
}
