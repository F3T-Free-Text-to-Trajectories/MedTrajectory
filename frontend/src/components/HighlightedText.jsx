import { ACTION_LABELS, CERTAINTY_LABELS, RESPONSE, classColor } from '../format'

/**
 * Renders a note with extracted medication mentions and side effects highlighted, so every
 * structured output can be checked against its source text.
 */
export default function HighlightedText({ text, mentions, activeIndex, onSelect }) {
  const marks = []
  mentions.forEach((m, i) => {
    marks.push({ start: m.start, end: m.end, kind: 'drug', i, color: classColor(m.drugClass) })
    for (const se of m.sideEffects || []) {
      if (se.end > se.start && se.end - se.start < 120) {
        marks.push({ start: se.start, end: se.end, kind: se.negated ? 'se-neg' : 'se', i })
      }
    }
  })
  marks.sort((a, b) => a.start - b.start || b.end - a.end)

  const parts = []
  let pos = 0
  for (const mk of marks) {
    if (mk.start < pos) continue // skip overlaps
    if (mk.start > pos) parts.push(<span key={`t${pos}`}>{text.slice(pos, mk.start)}</span>)
    const m = mentions[mk.i]
    const title = mk.kind === 'drug'
      ? `${m.conceptName}: ${ACTION_LABELS[m.action]} · ${CERTAINTY_LABELS[m.certainty]}${m.response ? ' · ' + RESPONSE[m.response].label : ''}`
      : mk.kind === 'se' ? 'Side effect' : 'Side effect (negated)'
    parts.push(
      <mark key={`m${mk.start}-${mk.kind}`} className={`hl hl-${mk.kind} ${activeIndex === mk.i ? 'hl-active' : ''}`}
            style={mk.kind === 'drug' ? { '--hl': mk.color } : undefined} title={title}
            onClick={onSelect ? () => onSelect(mk.i) : undefined}>
        {text.slice(mk.start, mk.end)}
      </mark>
    )
    pos = mk.end
  }
  if (pos < text.length) parts.push(<span key="tail">{text.slice(pos)}</span>)
  return <div className="note-text">{parts}</div>
}

/** Table of the structured attributes extracted for each mention. */
export function MentionTable({ mentions, activeIndex, onSelect }) {
  if (!mentions.length) return <p className="muted small">No in-scope medications found in this note.</p>
  return (
    <table className="table compact mention-table">
      <thead>
        <tr><th>Medication</th><th>Action</th><th>Status</th><th>Dose</th><th>Response</th><th>Side effects</th><th>Extractor</th></tr>
      </thead>
      <tbody>
        {mentions.map((m, i) => (
          <tr key={i} className={activeIndex === i ? 'active' : ''} onClick={() => onSelect && onSelect(i)}>
            <td><span className="swatch" style={{ background: classColor(m.drugClass) }} />{m.conceptName}
              <div className="muted small">“{m.matchedText}”</div></td>
            <td>{ACTION_LABELS[m.action]}{m.discontinuationReason && m.discontinuationReason !== 'UNKNOWN'
              ? <div className="muted small">reason: {m.discontinuationReason.replace('_', ' ').toLowerCase()}</div> : null}</td>
            <td>{CERTAINTY_LABELS[m.certainty]}{m.adherence && <div className="muted small">{m.adherence.replace('_', '-').toLowerCase()}</div>}</td>
            <td>{[m.dose, m.frequency, m.route].filter(Boolean).join(' · ') || '–'}</td>
            <td>{m.response ? <span className="resp"><span className="resp-dot" style={{ background: RESPONSE[m.response].color }} />{RESPONSE[m.response].label}</span> : '–'}</td>
            <td>{(m.sideEffects || []).map((s, j) => (
              <div key={j} className={s.negated ? 'negated' : ''}>{s.negated ? 'no ' : ''}{s.name}</div>))}
              {!(m.sideEffects || []).length && '–'}</td>
            <td className="small muted">{m.extractor}<div>{Math.round(m.confidence * 100)}%</div></td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
