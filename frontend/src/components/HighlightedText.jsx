import { useEffect, useRef, useState } from 'react'
import { ACTION_LABELS, CERTAINTY_LABELS, RESPONSE, classColor } from '../format'

/**
 * The note beside its table of extracted mentions, each in its own scroll area. Clicking a highlight scrolls the
 * table so that mention's row lines up with it, and clicking a row does the same for the highlight in the note.
 * On narrow screens the two stack and the page scrolls to the other one instead.
 */
export function LinkedNote({ text, mentions, copies = [], focusStart, onSelectMention }) {
  const [active, setActive] = useState(null)
  const notePane = useRef(null)
  const tablePane = useRef(null)
  // A mention picked elsewhere (e.g. on the timeline), identified by where it starts in the text:
  // select it and bring it into view on both sides.
  useEffect(() => {
    if (focusStart == null) return
    const i = mentions.findIndex(m => m.start === focusStart)
    if (i < 0) return
    setActive(i)
    const frame = requestAnimationFrame(() => {
      const mark = notePane.current?.querySelector(`mark.hl-drug[data-mention="${i}"]`)
      const row = tablePane.current?.querySelector(`tr[data-mention="${i}"]`)
      if (mark) alignWith(mark, notePane.current, null, null)
      if (row) alignWith(row, tablePane.current, mark, notePane.current, true)
    })
    return () => cancelAnimationFrame(frame)
  }, [focusStart, mentions])
  function select(i, clicked, fromNote) {
    setActive(i)
    onSelectMention && onSelectMention(mentions[i])
    const pane = fromNote ? tablePane.current : notePane.current
    const target = pane?.querySelector(fromNote ? `tr[data-mention="${i}"]` : `mark.hl-drug[data-mention="${i}"]`)
    if (target) alignWith(target, pane, clicked, fromNote ? notePane.current : tablePane.current)
  }
  return (
    <div className="doc-grid">
      <div className="doc-pane" ref={notePane}>
        <CopiedNotice copies={copies} />
        <HighlightedText text={text} mentions={mentions} copies={copies} activeIndex={active}
                         onSelect={(i, el) => select(i, el, true)} />
      </div>
      <div className="doc-pane" ref={tablePane}>
        <MentionTable mentions={mentions} activeIndex={active} onSelect={(i, el) => select(i, el, false)} />
      </div>
    </div>
  )
}

const scrollable = el => el && el.scrollHeight > el.clientHeight + 1 && getComputedStyle(el).overflowY !== 'visible'

/**
 * Scrolls `pane` so `target` sits at the same height as `clicked` does in its own pane. `pending` means `clicked`
 * is itself still scrolling into place: use where it will end up (a third of the way down).
 */
function alignWith(target, pane, clicked, clickedPane, pending = false) {
  if (!scrollable(pane)) {
    target.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
    return
  }
  const paneTop = pane.getBoundingClientRect().top
  const header = pane.querySelector('thead')?.offsetHeight || 0   // the table's header stays put at the top
  let want = clicked && clickedPane && scrollable(clickedPane) && !pending
    ? clicked.getBoundingClientRect().top - clickedPane.getBoundingClientRect().top
    : (clickedPane && scrollable(clickedPane) ? clickedPane.clientHeight : pane.clientHeight) / 3
  want = Math.max(header + 4, Math.min(want, pane.clientHeight - target.offsetHeight - 4))
  pane.scrollBy({ top: target.getBoundingClientRect().top - paneTop - want, behavior: 'smooth' })
}

/**
 * Renders a note with extracted medication mentions and side effects highlighted, so every
 * structured output can be checked against its source text.
 */
const fmtDate = d => (d ? new Date(d).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' }) : '?')

/** One line above a note that contains text from older notes or documents. */
export function CopiedNotice({ copies }) {
  if (!copies?.length) return null
  const copied = copies.filter(c => c.kind === 'COPIED'), pasted = copies.filter(c => c.kind === 'EMBEDDED')
  return (
    <p className="copied-notice small">
      {copied.length > 0 && <>Shaded text is copied from older notes ({[...new Set(copied.map(c => fmtDate(c.sourceDate)))].join(', ')}):
        its medications are counted on those notes, not again here. </>}
      {pasted.length > 0 && <>Text about earlier dates (a pasted document or a dated history,
        {' '}{[...new Set(pasted.map(c => fmtDate(c.sourceDate)))].join(', ')}) is placed on the timeline at those dates.</>}
    </p>
  )
}

/** Where a mention's text comes from, if not the note itself. */
export function originLabel(m) {
  if (m.copiedFrom) return `copied from the note of ${fmtDate(m.sourceDate)}, not counted again`
  if (m.sourceDate) return `dated ${fmtDate(m.sourceDate)} (earlier text in this note)`
  return null
}

export default function HighlightedText({ text, mentions, copies = [], activeIndex, onSelect }) {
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
            data-mention={mk.i} onClick={onSelect ? e => onSelect(mk.i, e.currentTarget) : undefined}>
        {text.slice(mk.start, mk.end)}
      </mark>
    )
    pos = mk.end
  }
  if (pos < text.length) parts.push(<span key="tail">{text.slice(pos)}</span>)
  return <div className="note-text">{copies.length ? shadeCopies(parts, text, copies) : parts}</div>
}

/** Wraps the rendered pieces of a note in shading for its copied stretches (pieces are cut at their edges). */
function shadeCopies(parts, text, copies) {
  // the start of each rendered piece, from the keys set above (t<pos>, m<start>-<kind>, tail)
  const out = []
  let group = null
  const regionAt = pos => copies.find(c => c.start <= pos && pos < c.end)
  let pos = 0
  for (const p of parts) {
    const start = p.key === 'tail' ? pos : Number(String(p.key).slice(1).split('-')[0])
    const len = typeof p.props.children === 'string' ? p.props.children.length : 0
    const pieces = []
    if (p.type === 'span' && len) {           // plain text may cross a region edge: cut it there
      let a = start
      const edges = copies.flatMap(c => [c.start, c.end]).filter(e => e > start && e < start + len).sort((x, y) => x - y)
      for (const e of [...edges, start + len]) {
        pieces.push({ start: a, node: <span key={`t${a}`}>{text.slice(a, e)}</span> })
        a = e
      }
    } else {
      pieces.push({ start, node: p })
    }
    for (const piece of pieces) {
      const r = regionAt(piece.start)
      if (!group || group.r !== r) {
        group = { r, nodes: [] }
        out.push(group)
      }
      group.nodes.push(piece.node)
    }
    pos = start + len
  }
  return out.map((g, i) => g.r
    ? <span key={`c${i}`} className={`copied copied-${g.r.kind.toLowerCase()}`}
            title={g.r.kind === 'COPIED' ? `Copied from note ${g.r.sourceNoteId} of ${fmtDate(g.r.sourceDate)}`
              : `Refers to ${fmtDate(g.r.sourceDate)}: a pasted document or a dated history`}>{g.nodes}</span>
    : <span key={`c${i}`}>{g.nodes}</span>)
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
          <tr key={i} data-mention={i} className={activeIndex === i ? 'active' : ''}
              onClick={e => onSelect && onSelect(i, e.currentTarget)}>
            <td><span className="swatch" style={{ background: classColor(m.drugClass) }} />{m.conceptName}
              <div className="muted small">“{m.matchedText}”</div></td>
            <td>{ACTION_LABELS[m.action]}{m.discontinuationReason && m.discontinuationReason !== 'UNKNOWN'
              ? <div className="muted small">reason: {m.discontinuationReason.replace('_', ' ').toLowerCase()}</div> : null}</td>
            <td>{CERTAINTY_LABELS[m.certainty]}{m.adherence && <div className="muted small">{m.adherence.replace('_', '-').toLowerCase()}</div>}
              {originLabel(m) && <div className={`small ${m.copiedFrom ? 'copied-label' : 'pasted-label'}`}>{originLabel(m)}</div>}</td>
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
