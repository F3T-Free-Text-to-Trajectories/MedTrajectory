import { useMemo, useRef, useState } from 'react'
import { useWidth } from '../hooks'
import {
  ACTION_LABELS, CERTAINTY_LABELS, END_LABELS, PATTERN, REASON_LABELS, RESPONSE,
  classColor, classLabel, fmtDate
} from '../format'

const CLASS_ORDER = ['ANTIPSYCHOTIC', 'ANTIDEPRESSANT', 'MOOD_STABILISER', 'ANXIOLYTIC_HYPNOTIC', 'ANTICHOLINERGIC', 'OTHER']
const LABEL_W = 176
const AXIS_H = 30
const PATTERN_H = 30
const POLY_H = 26
const ROW_H = 38
const DAY = 86400000
const ZOOMS = [1, 2, 4, 8]

const t = d => new Date(d + 'T00:00:00Z').getTime()
const POLY = {
  ANTIPSYCHOTIC: { label: 'Antipsychotic', long: 'Antipsychotic polypharmacy', color: '#d03b3b', shade: 'rgba(208,59,59,0.08)' },
  PSYCHOTROPIC: { label: 'Psychotropic', long: 'Psychotropic polypharmacy', color: '#c98500', shade: 'rgba(237,161,0,0.08)' }
}
const polyOf = type => POLY[type] || POLY.PSYCHOTROPIC

/**
 * Responsive medication-trajectory timeline: one swim-lane per medication with exposure
 * episodes, the dated evidence behind them (note mentions and structured records), derived
 * polypharmacy periods and treatment-pattern events.
 */
export default function Timeline({ trajectory, onOpenDocument, selectedDocId, selectedStart }) {
  const [wrapRef, width] = useWidth()
  const scrollRef = useRef(null)
  const [zoom, setZoom] = useState(1)
  const [tip, setTip] = useState(null)

  const model = useMemo(() => buildModel(trajectory), [trajectory])
  if (!model.rows.length) {
    return <p className="muted">No in-scope medication evidence for this patient.</p>
  }

  const plotW = Math.max(320, (width - LABEL_W - 2) * zoom)
  const [t0, t1] = model.domain
  const x = ms => ((ms - t0) / (t1 - t0)) * plotW
  const rowsTop = AXIS_H + PATTERN_H + POLY_H
  const height = rowsTop + model.rows.length * ROW_H + 8
  const ticks = makeTicks(t0, t1, plotW)

  const show = (e, content) => {
    const box = wrapRef.current.getBoundingClientRect()
    setTip({ x: e.clientX - box.left, y: e.clientY - box.top, content })
  }
  const hide = () => setTip(null)

  return (
    <div className="timeline" ref={wrapRef}>
      <div className="timeline-toolbar">
        <div className="legend small timeline-legend">
          <span><svg width="22" height="10"><rect x="1" y="1" width="20" height="8" rx="3" fill="#2a78d6" /></svg>Exposure episode</span>
          <span><svg width="12" height="12"><circle cx="6" cy="6" r="4.5" fill="#fff" stroke="#2a78d6" strokeWidth="2" /></svg>Note mention</span>
          {Object.entries(RESPONSE).map(([k, r]) => (
            <span key={k}><svg width="12" height="12"><circle cx="6" cy="6" r="5" fill={r.color} /></svg>{r.short}</span>
          ))}
          <span><svg width="12" height="12"><path d="M6 1 L11 10 L1 10 Z" fill="#6250d6" /></svg>Side effect</span>
          <span><svg width="12" height="12"><path d="M6 1.8 L10.6 9.6 L1.4 9.6 Z" fill="#fff" stroke="#6250d6" strokeWidth="1.5" /></svg>Side effect resolved after stop</span>
          <span><svg width="6" height="12"><line x1="3" y1="1" x2="3" y2="11" stroke="#52514e" strokeWidth="2" /></svg>Prescription record</span>
          <span><svg width="12" height="12"><circle cx="6" cy="6" r="4.5" fill="none" stroke="#8a8984" strokeWidth="1.5" strokeDasharray="2 2" /></svg>Historical / planned / declined</span>
          {model.patternTypes.length > 0 && <span className="legend-group">Treatment events:</span>}
          {model.patternTypes.map(k => (
            <span key={k}><svg width="12" height="12"><path d="M6 0.5 L11.5 6 L6 11.5 L0.5 6 Z" fill={PATTERN[k]?.color || '#52514e'} /></svg>
              {PATTERN[k]?.label || k}</span>
          ))}
          {model.polyTypes.length > 0 && <span className="legend-group">Polypharmacy:</span>}
          {model.polyTypes.map(k => (
            <span key={k}><svg width="22" height="10"><rect x="1" y="1.5" width="20" height="7" rx="3" fill={POLY[k].color} /></svg>
              {POLY[k].label}</span>
          ))}
        </div>
        <div className="zoom" role="group" aria-label="Zoom">
          {ZOOMS.map(z => (
            <button key={z} className={`btn btn-sm ${zoom === z ? 'btn-primary' : 'btn-ghost'}`} onClick={() => setZoom(z)}
                    aria-pressed={zoom === z}>{z === 1 ? 'Fit' : `${z}×`}</button>
          ))}
        </div>
      </div>

      <div className="timeline-body">
        {/* Fixed label column */}
        <svg width={LABEL_W} height={height} className="timeline-labels" aria-hidden="true">
          <text x={8} y={AXIS_H + PATTERN_H / 2 + 4} className="tl-lane-label">Treatment events</text>
          <text x={8} y={AXIS_H + PATTERN_H + POLY_H / 2 + 4} className="tl-lane-label">Polypharmacy</text>
          {model.rows.map((r, i) => {
            const y = rowsTop + i * ROW_H
            return (
              <g key={r.conceptId}>
                <rect x={8} y={y + ROW_H / 2 - 5} width={10} height={10} rx={2} fill={classColor(r.drugClass)} />
                <text x={24} y={y + ROW_H / 2 - 1} className="tl-drug">{truncate(r.name, 19)}</text>
                <text x={24} y={y + ROW_H / 2 + 11} className="tl-class">{classLabel(r.drugClass)}</text>
              </g>
            )
          })}
        </svg>

        <div className="timeline-scroll" ref={scrollRef}>
          <svg width={plotW} height={height} role="img"
               aria-label={`Medication timeline for patient ${trajectory.patientId}`} onMouseLeave={hide}>
            {/* Row backgrounds */}
            {model.rows.map((r, i) => (
              <rect key={r.conceptId} x={0} y={rowsTop + i * ROW_H} width={plotW} height={ROW_H}
                    fill={i % 2 ? '#f6f6f4' : '#fcfcfb'} />
            ))}

            {/* Axis and grid */}
            {ticks.map(tk => (
              <g key={tk.ms}>
                <line x1={x(tk.ms)} x2={x(tk.ms)} y1={AXIS_H - 6} y2={height} stroke={tk.major ? '#e1e0dc' : '#efeeea'} />
                {tk.label && <text x={x(tk.ms) + 4} y={AXIS_H - 10} className="tl-tick">{tk.label}</text>}
              </g>
            ))}
            <line x1={0} x2={plotW} y1={AXIS_H - 0.5} y2={AXIS_H - 0.5} stroke="#c9c8c2" />

            {/* Polypharmacy shading behind medication rows */}
            {trajectory.polypharmacy.map((p, i) => (
              <rect key={`shade-${i}`} x={x(t(p.start))} width={Math.max(2, x(t(p.end) + DAY) - x(t(p.start)))}
                    y={rowsTop} height={model.rows.length * ROW_H}
                    fill={polyOf(p.type).shade} />
            ))}

            {/* Polypharmacy lane */}
            {trajectory.polypharmacy.map((p, i) => {
              const y = AXIS_H + PATTERN_H + (p.type === 'ANTIPSYCHOTIC' ? 5 : 15)
              const color = polyOf(p.type).color
              const label = polyOf(p.type).long
              return (
                <rect key={`poly-${i}`} x={x(t(p.start))} y={y} height={7} rx={3}
                      width={Math.max(4, x(t(p.end) + DAY) - x(t(p.start)))} fill={color}
                      onMouseMove={e => show(e, <>
                        <b>{label}</b>
                        <div>{fmtDate(p.start)} – {fmtDate(p.end)}</div>
                        <div>Up to {p.maxConcurrent} concurrently: {p.conceptNames.join(', ')}</div>
                      </>)} />
              )
            })}

            {/* Treatment pattern events */}
            {trajectory.patterns.map((p, i) => {
              const same = trajectory.patterns.slice(0, i).filter(q => Math.abs(x(t(q.date)) - x(t(p.date))) < 12).length
              const cx = x(t(p.date)) + same * 13
              const cy = AXIS_H + PATTERN_H / 2
              const color = PATTERN[p.type]?.color || '#52514e'
              return (
                <g key={`pat-${i}`} onMouseMove={e => show(e, <>
                  <b>{PATTERN[p.type]?.label || p.type}</b>
                  <div>{fmtDate(p.date)}</div>
                  <div>{p.description}</div>
                  <div className="muted">Confidence {Math.round(p.confidence * 100)}%</div>
                </>)}>
                  <circle cx={cx} cy={cy} r={11} fill="transparent" />
                  <path d={`M${cx} ${cy - 7} L${cx + 7} ${cy} L${cx} ${cy + 7} L${cx - 7} ${cy} Z`} fill={color}
                        stroke="#fcfcfb" strokeWidth="2" />
                </g>
              )
            })}

            {/* Medication rows */}
            {model.rows.map((r, i) => {
              const cy = rowsTop + i * ROW_H + ROW_H / 2
              const color = classColor(r.drugClass)
              return (
                <g key={r.conceptId}>
                  {r.episodes.map((e, j) => {
                    const x0 = x(t(e.start))
                    const x1 = Math.max(x0 + 4, x(t(e.end) + DAY))
                    return (
                      <g key={j} onMouseMove={ev => show(ev, <EpisodeTip e={e} />)}>
                        <rect x={x0} y={cy - 6} width={x1 - x0} height={12} rx={4} fill={color}
                              opacity={e.endReason === 'LAPSED' ? 0.55 : 0.9} />
                        {(e.endReason === 'STOPPED' || e.endReason === 'SWITCHED') &&
                          <rect x={x1 - 3} y={cy - 9} width={3} height={18} rx={1} fill="#0b0b0b" />}
                        {e.endReason === 'ONGOING' &&
                          <path d={`M${x1} ${cy - 7} L${x1 + 7} ${cy} L${x1} ${cy + 7} Z`} fill={color} />}
                      </g>
                    )
                  })}
                  {r.observations.filter(o => o.source === 'STRUCTURED').map((o, j) => (
                    <line key={`s${j}`} x1={x(t(o.date))} x2={x(t(o.date))} y1={cy + 8} y2={cy + 14}
                          stroke="#52514e" strokeWidth="1.5"
                          onMouseMove={ev => show(ev, <ObsTip o={o} />)} />
                  ))}
                  {r.observations.filter(o => o.source === 'NOTE').map((o, j) => {
                    const ox = x(t(o.date))
                    const current = o.certainty === 'CURRENT'
                    const fill = o.response ? RESPONSE[o.response].color : '#ffffff'
                    // the mention selected in the note panel, or every mention of an opened note
                    const selected = selectedDocId && o.docId === selectedDocId
                      && (selectedStart == null || o.mentionStart === selectedStart)
                    return (
                      <g key={`n${j}`} className="tl-hit" onMouseMove={ev => show(ev, <ObsTip o={o} />)}
                         onClick={() => onOpenDocument && onOpenDocument(o.docId, o.mentionStart)}>
                        <circle cx={ox} cy={cy} r={10} fill="transparent" />
                        {/* a side effect present (filled), including one that persisted after a stop (negative
                            dechallenge); one that resolved after a stop (positive dechallenge) is hollow */}
                        {presentSideEffects(o).length > 0 &&
                          <path d={`M${ox} ${cy - 19} L${ox + 5} ${cy - 11} L${ox - 5} ${cy - 11} Z`} fill="#6250d6" />}
                        {resolvedAfterStop(o).length > 0 && (() => {
                          const dx = presentSideEffects(o).length > 0 ? 12 : 0
                          return <path d={`M${ox + dx} ${cy - 18.2} L${ox + dx + 4.6} ${cy - 11.4} L${ox + dx - 4.6} ${cy - 11.4} Z`}
                                       fill="#fff" stroke="#6250d6" strokeWidth="1.5" />
                        })()}
                        {current ? (
                          <circle cx={ox} cy={cy} r={5} fill={fill} stroke={o.response ? '#fcfcfb' : color}
                                  strokeWidth={2} />
                        ) : (
                          <circle cx={ox} cy={cy} r={4.5} fill="#fcfcfb" stroke="#8a8984" strokeWidth={1.5}
                                  strokeDasharray="2 2" />
                        )}
                        {selected && <circle cx={ox} cy={cy} r={9} fill="none" stroke="#0b0b0b" strokeWidth={1.5} />}
                      </g>
                    )
                  })}
                </g>
              )
            })}
          </svg>
        </div>
      </div>
      {tip && (
        <div className="tl-tooltip" style={{
          left: Math.min(tip.x + 14, (width || 600) - 300),
          top: tip.y + 14
        }}>{tip.content}</div>
      )}
    </div>
  )
}

function EpisodeTip({ e }) {
  return (
    <>
      <b>{e.conceptName}</b>
      <div>{fmtDate(e.start)} – {fmtDate(e.end)}</div>
      <div>{END_LABELS[e.endReason]}{e.discontinuationReason ? `: ${REASON_LABELS[e.discontinuationReason]}` : ''}</div>
      {e.doses.length > 0 && <div>Doses: {e.doses.slice(0, 6).join(', ')}</div>}
      {e.sideEffects.length > 0 && <div>Side effects: {e.sideEffects.join(', ')}</div>}
      {e.afterStop?.length > 0 && <div>After stopping: {afterStopText(e.afterStop)}</div>}
      {e.laterOutcomes > 0 && (
        <div className="muted">
          Outcome includes {e.laterOutcomes} historical mention{e.laterOutcomes === 1 ? '' : 's'} in later notes
        </div>
      )}
      <div className="muted">{e.noteObservations} note mention(s) · {e.structuredObservations} record(s)
        {e.startExplicit ? '' : ' · start inferred'}</div>
    </>
  )
}

// what notes recorded after a drug was stopped, in words ("RELAPSE", "NEW_EFFECT: Weight gain")
const AFTER_STOP = {
  SIDE_EFFECT_RESOLVED: 'resolved: positive dechallenge', SIDE_EFFECT_PERSISTED: 'persisted: negative dechallenge',
  RELAPSE: 'relapse', IMPROVEMENT: 'improved', DISCONTINUATION_SYMPTOMS: 'withdrawal symptoms', NEW_EFFECT: 'new',
}
/** Side effects a note says resolved after the drug was stopped (drawn as a hollow triangle). */
function resolvedAfterStop(o) {
  return (o.afterStop || []).filter(x => x.startsWith('SIDE_EFFECT_RESOLVED: ')).map(x => x.slice('SIDE_EFFECT_RESOLVED: '.length))
}
/** Side effects present at the mention (filled triangle): not those it says resolved after a stop ("has eased"). */
function presentSideEffects(o) {
  const resolved = resolvedAfterStop(o)
  return (o.sideEffects || []).filter(name => !resolved.includes(name))
}
function afterStopText(items) {
  return (items || []).map(x => {
    const [kind, name] = x.split(': ')
    const word = AFTER_STOP[kind] || kind.toLowerCase()
    return name ? `${name} (${word})` : word
  }).join(', ')
}

function ObsTip({ o }) {
  return (
    <>
      <div><b>{o.conceptName}</b> · {fmtDate(o.date)}</div>
      <div>{o.source === 'STRUCTURED' ? 'Prescription record' : ACTION_LABELS[o.action]}
        {o.dose ? ` · ${o.dose}` : ''}{o.certainty !== 'CURRENT' ? ` · ${CERTAINTY_LABELS[o.certainty]}` : ''}</div>
      {o.response && <div>{RESPONSE[o.response].icon} {RESPONSE[o.response].label}</div>}
      {o.sideEffects.length > 0 && <div>Side effects: {o.sideEffects.join(', ')}</div>}
      {o.afterStop?.length > 0 && <div>After stopping: {afterStopText(o.afterStop)}</div>}
      {o.adherence && o.adherence !== 'ADHERENT' && <div>Adherence: {o.adherence.replace('_', '-').toLowerCase()}</div>}
      {o.discontinuationReason && <div>Reason: {REASON_LABELS[o.discontinuationReason]}</div>}
      {o.evidence && <div className="tl-evidence">“{truncate(o.evidence, 220)}”</div>}
      {o.source === 'NOTE' && <div className="muted">Click to open the source note</div>}
    </>
  )
}

function truncate(s, n) {
  return s && s.length > n ? s.slice(0, n - 1) + '…' : s
}

function buildModel(tr) {
  const rows = new Map()
  const row = (id, name, cls) => {
    if (!rows.has(id)) rows.set(id, { conceptId: id, name, drugClass: cls, episodes: [], observations: [], first: Infinity })
    return rows.get(id)
  }
  for (const e of tr.episodes) {
    const r = row(e.conceptId, e.conceptName, e.drugClass)
    r.episodes.push(e)
    r.first = Math.min(r.first, t(e.start))
  }
  for (const o of tr.observations) {
    const r = row(o.conceptId, o.conceptName, o.drugClass)
    r.observations.push(o)
    r.first = Math.min(r.first, t(o.date))
  }
  const list = [...rows.values()].sort((a, b) =>
    (CLASS_ORDER.indexOf(a.drugClass) - CLASS_ORDER.indexOf(b.drugClass)) || (a.first - b.first))
  const dates = [
    ...tr.episodes.flatMap(e => [t(e.start), t(e.end)]),
    ...tr.observations.map(o => t(o.date)),
    ...(tr.firstDate ? [t(tr.firstDate)] : []),
    ...(tr.lastDate ? [t(tr.lastDate)] : [])
  ]
  let lo = Math.min(...dates)
  let hi = Math.max(...dates)
  if (!isFinite(lo)) { lo = Date.now() - 365 * DAY; hi = Date.now() }
  const pad = Math.max(30 * DAY, (hi - lo) * 0.03)
  const patternTypes = Object.keys(PATTERN).filter(k => tr.patterns.some(p => p.type === k))
    .concat([...new Set(tr.patterns.map(p => p.type))].filter(k => !PATTERN[k]))
  const polyTypes = Object.keys(POLY).filter(k => tr.polypharmacy.some(p => polyOf(p.type) === POLY[k]))
  return { rows: list, domain: [lo - pad, hi + pad], patternTypes, polyTypes }
}

function makeTicks(t0, t1, width) {
  const months = (t1 - t0) / (30.44 * DAY)
  const pxPerMonth = width / Math.max(1, months)
  const step = [1, 3, 6, 12, 24, 60].find(s => s * pxPerMonth >= 64) || 120
  const start = new Date(t0)
  let d = new Date(Date.UTC(start.getUTCFullYear(), 0, 1))
  const out = []
  const fmtMonth = new Intl.DateTimeFormat('en-GB', { month: 'short', timeZone: 'UTC' })
  while (d.getTime() <= t1) {
    if (d.getTime() >= t0) {
      const isYear = d.getUTCMonth() === 0
      const label = step >= 12 ? String(d.getUTCFullYear())
        : isYear ? `${d.getUTCFullYear()}` : fmtMonth.format(d)
      out.push({ ms: d.getTime(), label, major: isYear })
    }
    d = new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + step, 1))
  }
  return out
}
