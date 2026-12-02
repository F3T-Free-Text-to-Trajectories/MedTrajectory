import { useMemo, useState } from 'react'
import { useWidth } from '../hooks'
import { fmtDate } from '../format'

// Categorical slots in fixed order. Colour follows the drug, never its rank in a given chart.
export const SLOTS = ['#2a78d6', '#eb6834', '#1baf7a', '#eda100', '#e87ba4', '#008300', '#6250d6', '#e34948']
export const OTHER_COLOR = '#a8a79f'

/** Assigns slots to concept ids in the order given; ids past the eighth slot share the "other" grey. */
export function colorMap(conceptIds) {
  const map = new Map()
  for (const id of conceptIds) {
    if (!id || id === 'other' || map.has(id)) continue
    if (map.size < SLOTS.length) map.set(id, SLOTS[map.size])
  }
  return id => map.get(id) || OTHER_COLOR
}

export function Legend({ items, bare }) {
  const content = items.map(i => (
        <span key={i.key} role="listitem" className="legend-item">
          <span className={`swatch ${i.line ? 'swatch-line' : 'swatch-square'}`} style={{ background: i.color }} aria-hidden="true" />
          {i.label}
        </span>
      ))
  return bare ? <>{content}</> : <div className="legend" role="list">{content}</div>
}

export function ViewToggle({ value, onChange, options }) {
  return (
    <div className="segmented" role="group">
      {options.map(o => (
        <button key={o.value} type="button" className={value === o.value ? 'on' : ''} aria-pressed={value === o.value}
                onClick={() => onChange(o.value)}>{o.label}</button>
      ))}
    </div>
  )
}

function Tip({ tip, width }) {
  if (!tip) return null
  return (
    <div className="tl-tooltip" style={{ left: Math.max(0, Math.min(tip.x + 14, width - 290)), top: tip.y + 14 }}>
      {tip.content}
    </div>
  )
}

const niceMax = v => {
  if (v <= 0) return 1
  const p = Math.pow(10, Math.floor(Math.log10(v)))
  for (const m of [1, 2, 2.5, 5, 10]) if (m * p >= v) return m * p
  return 10 * p
}

/**
 * Multi-series line chart with a crosshair tooltip. Values may be null (suppressed or not computable),
 * which breaks the line rather than drawing it at zero.
 *
 * @param x        category labels
 * @param ticks    indices of x to label
 * @param series   [{ key, label, color, values }]
 * @param format   value formatter for axis and tooltip
 * @param extra    optional (index) => tooltip footer
 */
export function LineChart({ x, ticks, tickLabel = i => x[i], series, format = v => v, yMax, height = 280,
                            tipTitle = i => x[i], extra, ariaLabel }) {
  const [ref, width] = useWidth()
  const [hover, setHover] = useState(null)
  const m = { l: 44, r: 12, t: 10, b: 26 }
  const w = Math.max(260, width)
  const iw = w - m.l - m.r
  const ih = height - m.t - m.b
  const max = yMax ?? niceMax(Math.max(1, ...series.flatMap(s => s.values.filter(v => v != null))))
  const xs = i => m.l + (x.length <= 1 ? iw / 2 : (i * iw) / (x.length - 1))
  const ys = v => m.t + ih - (v / max) * ih
  const yTicks = [0, 0.25, 0.5, 0.75, 1].map(f => f * max)

  const paths = series.map(s => {
    let d = ''
    let pen = false
    s.values.forEach((v, i) => {
      // Zero is reported in the tooltip and table but not drawn: a line along the baseline reads as clutter.
      if (v == null || v === 0) { pen = false; return }
      d += `${pen ? 'L' : 'M'}${xs(i).toFixed(1)},${ys(v).toFixed(1)}`
      pen = true
    })
    return d
  })

  const onMove = e => {
    const r = e.currentTarget.getBoundingClientRect()
    const px = e.clientX - r.left
    const i = Math.round(((px - m.l) / iw) * (x.length - 1))
    if (i < 0 || i >= x.length) return setHover(null)
    setHover({ i, x: px, y: e.clientY - r.top })
  }

  const tip = hover && {
    x: hover.x, y: hover.y,
    content: (
      <>
        <b>{tipTitle(hover.i)}</b>
        {series.map(s => ({ s, v: s.values[hover.i] }))
          .sort((a, b) => (b.v ?? -1) - (a.v ?? -1))
          .map(({ s, v }) => (
            <div key={s.key} className="tip-row">
              <span className="swatch swatch-line" style={{ background: s.color }} />
              <span className="tip-name">{s.label}</span>
              <span className="tip-val">{v == null ? (s.suppressedText ?? 'suppressed') : format(v)}</span>
            </div>
          ))}
        {extra && <div className="muted">{extra(hover.i)}</div>}
      </>
    )
  }

  return (
    <div ref={ref} className="chart" style={{ position: 'relative' }}>
      <svg width={w} height={height} role="img" aria-label={ariaLabel} onMouseMove={onMove}
           onMouseLeave={() => setHover(null)}>
        {yTicks.map(t => (
          <g key={t}>
            <line x1={m.l} x2={w - m.r} y1={ys(t)} y2={ys(t)} className="grid" />
            <text x={m.l - 6} y={ys(t)} className="axis" textAnchor="end" dominantBaseline="middle">{format(t)}</text>
          </g>
        ))}
        {ticks.map(i => (
          <text key={i} x={xs(i)} y={height - 8} className="axis" textAnchor="middle">{tickLabel(i)}</text>
        ))}
        {hover && <line x1={xs(hover.i)} x2={xs(hover.i)} y1={m.t} y2={m.t + ih} className="crosshair" />}
        {series.map((s, si) => (
          <path key={s.key} d={paths[si]} fill="none" stroke={s.color} strokeWidth={2} strokeLinejoin="round"
                strokeLinecap="round" />
        ))}
        {hover && series.map(s => s.values[hover.i] != null && s.values[hover.i] !== 0 && (
          <circle key={s.key} cx={xs(hover.i)} cy={ys(s.values[hover.i])} r={4} fill={s.color}
                  stroke="var(--surface-1)" strokeWidth={2} />
        ))}
      </svg>
      <Tip tip={tip} width={w} />
    </div>
  )
}

/** Thin column strip sharing the x positions of a LineChart above it (e.g. patients in follow-up). */
export function StripChart({ x, values, label, format = v => v, height = 54, tipTitle = i => x[i] }) {
  const [ref, width] = useWidth()
  const [hover, setHover] = useState(null)
  const m = { l: 44, r: 12 }
  const w = Math.max(260, width)
  const iw = w - m.l - m.r
  const max = Math.max(1, ...values.filter(v => v != null))
  const step = x.length <= 1 ? iw : iw / (x.length - 1)
  const bw = Math.max(1, Math.min(14, step - 2))
  return (
    <div ref={ref} className="chart" style={{ position: 'relative' }}>
      <svg width={w} height={height} role="img" aria-label={label} onMouseLeave={() => setHover(null)}>
        <text x={m.l - 6} y={12} className="axis" textAnchor="end">{format(max)}</text>
        <line x1={m.l} x2={w - m.r} y1={height - 1} y2={height - 1} className="grid" />
        {values.map((v, i) => {
          const cx = m.l + i * step
          const h = v == null ? 0 : Math.max(1, ((height - 6) * v) / max)
          return (
            <g key={i} onMouseMove={e => {
              const r = e.currentTarget.ownerSVGElement.getBoundingClientRect()
              setHover({ i, x: e.clientX - r.left, y: e.clientY - r.top })
            }}>
              <rect x={cx - step / 2} y={0} width={step} height={height} fill="transparent" />
              <rect x={cx - bw / 2} y={height - 1 - h} width={bw} height={h} rx={Math.min(2, bw / 2)}
                    fill={hover?.i === i ? '#77766f' : '#c9c8c2'} />
            </g>
          )
        })}
      </svg>
      <Tip width={w} tip={hover && {
        x: hover.x, y: hover.y,
        content: <><b>{tipTitle(hover.i)}</b><div>{label}: {values[hover.i] == null ? 'suppressed' : format(values[hover.i])}</div></>
      }} />
    </div>
  )
}

/**
 * Sankey of lines of treatment. Node height is proportional to patients; suppressed nodes are drawn
 * at a minimum height and labelled "<k". Links are only present when not suppressed.
 */
export function Sankey({ sequences, colorOf, k, onSelect }) {
  const [ref, width] = useWidth()
  const [hover, setHover] = useState(null)
  const w = Math.max(600, width)
  const levels = sequences.levels
  const nodeW = 12
  const labelW = 132
  const m = { t: 24, b: 8, l: 4, r: labelW }
  const colGap = (w - m.l - m.r - nodeW) / Math.max(1, levels - 1)
  const gap = 10

  const layout = useMemo(() => {
    const byLevel = Array.from({ length: levels }, () => [])
    sequences.nodes.forEach(n => byLevel[n.level - 1]?.push(n))
    byLevel.forEach(col => col.sort((a, b) => (a.conceptId === 'other') - (b.conceptId === 'other')
      || (b.patients.value ?? 0) - (a.patients.value ?? 0)))
    const total = Math.max(1, sequences.patients.value ?? 1)
    const maxNodes = Math.max(1, ...byLevel.map(c => c.length))
    const height = Math.max(260, Math.min(560, 40 + maxNodes * 44))
    const avail = height - m.t - m.b - gap * (maxNodes - 1)
    const scale = avail / total
    const pos = new Map()
    byLevel.forEach((col, li) => {
      let y = m.t
      col.forEach(n => {
        const h = n.patients.suppressed ? 4 : Math.max(3, (n.patients.value ?? 0) * scale)
        pos.set(n.id, { n, x: m.l + li * colGap, y, h, outY: y, inY: y })
        y += h + gap
      })
    })
    const links = [...sequences.links]
      .sort((a, b) => (pos.get(a.source)?.y ?? 0) - (pos.get(b.source)?.y ?? 0)
        || (pos.get(a.target)?.y ?? 0) - (pos.get(b.target)?.y ?? 0))
      .map(l => {
        const s = pos.get(l.source), t = pos.get(l.target)
        if (!s || !t) return null
        const th = Math.max(1, (l.patients.value ?? 0) * scale)
        const y0 = s.outY + th / 2, y1 = t.inY + th / 2
        s.outY += th; t.inY += th
        const x0 = s.x + nodeW, x1 = t.x, cx = (x0 + x1) / 2
        return { l, s, t, th, d: `M${x0},${y0}C${cx},${y0} ${cx},${y1} ${x1},${y1}` }
      }).filter(Boolean)
    return { pos, links, height }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sequences, w])

  const ordinal = n => ['1st', '2nd', '3rd'][n - 1] || `${n}th`
  const tipFor = (x, y, content) => setHover({ x, y, content })
  const local = e => {
    const r = ref.current.getBoundingClientRect()
    return [e.clientX - r.left, e.clientY - r.top]
  }

  return (
    <div ref={ref} className="chart chart-scroll" style={{ position: 'relative' }}>
      <svg width={w} height={layout.height} role="img" aria-label="Sequence of antipsychotic treatments"
           onMouseLeave={() => setHover(null)}>
        {Array.from({ length: levels }, (_, i) => (
          <text key={i} x={m.l + i * colGap} y={12} className="axis">{ordinal(i + 1)} antipsychotic</text>
        ))}
        {layout.links.map(({ l, s, t, th, d }) => {
          const active = hover?.link === l
          return (
            <path key={l.source + l.target} d={d} fill="none" stroke={colorOf(s.n.conceptId)} strokeWidth={th}
                  strokeOpacity={active ? 0.55 : 0.28} style={{ cursor: 'default' }}
                  onMouseMove={e => { const [x, y] = local(e); setHover({ x, y, link: l, content: (
                    <><b>{s.n.name} → {t.n.name}</b>
                      <div>{l.patients.value} patients</div>
                      <div className="muted">{ordinal(s.n.level)} to {ordinal(t.n.level)} antipsychotic</div></>) }) }} />
          )
        })}
        {[...layout.pos.values()].map(({ n, x, y, h }) => (
          <g key={n.id} onMouseMove={e => { const [mx, my] = local(e); tipFor(mx, my, (
            <><b>{n.name}</b><div>{ordinal(n.level)} antipsychotic</div>
              <div>{n.patients.suppressed ? `fewer than ${k} patients` : `${n.patients.value} patients`}</div></>)) }}
             onClick={onSelect && n.conceptId !== 'other' ? () => onSelect(n) : undefined}
             style={{ cursor: onSelect && n.conceptId !== 'other' ? 'pointer' : 'default' }}>
            <rect x={x} y={y} width={nodeW} height={h} rx={2} fill={colorOf(n.conceptId)} />
            {h >= 11 && (
              <text x={x + nodeW + 5} y={y + Math.min(h / 2, 12)} className="node-label" dominantBaseline="middle">
                {n.name} <tspan className="axis">{n.patients.suppressed ? `<${k}` : n.patients.value}</tspan>
              </text>
            )}
          </g>
        ))}
      </svg>
      <Tip tip={hover} width={w} />
    </div>
  )
}

/** Greedy lane assignment so concurrent episodes in one patient row do not overlap. */
function lanes(episodes) {
  const ends = []
  return episodes.map(e => {
    let lane = ends.findIndex(end => end < e.start)
    if (lane < 0) { lane = ends.length; ends.push(e.end) } else ends[lane] = e.end
    return lane
  })
}

const DAY = 86400000
const toDay = d => Math.floor(Date.parse(d + 'T00:00:00Z') / DAY)

/**
 * Compact stacked patient timelines: one row per patient, episodes coloured by drug, failure (▼) and
 * treatment-resistance (◆) markers, antipsychotic polypharmacy as a dark underline.
 *
 * @param aligned when true, x is time since each patient's first antipsychotic
 */
export function PatientStack({ rows, domain, colorOf, aligned, onOpen }) {
  const [ref, width] = useWidth()
  const [hover, setHover] = useState(null)
  const w = Math.max(560, width)
  const m = { l: 92, r: 14, t: 22 }
  const iw = w - m.l - m.r

  const prepared = useMemo(() => rows.map(r => {
    const off = aligned && r.firstAntipsychoticDate ? toDay(r.firstAntipsychoticDate) : 0
    const eps = [...r.episodes].sort((a, b) => a.start.localeCompare(b.start))
      .map(e => ({ ...e, s: toDay(e.start) - off, e: toDay(e.end) - off }))
    const ln = lanes(eps.map(e => ({ start: e.s, end: e.e })))
    const n = Math.max(1, ...ln.map(l => l + 1))
    return {
      r, eps, ln, n, h: Math.max(22, n * 6 + 14),
      poly: r.polypharmacy.filter(p => p.type === 'ANTIPSYCHOTIC').map(p => ({ s: toDay(p.start) - off, e: toDay(p.end) - off })),
      events: r.events.map(ev => ({ ...ev, d: toDay(ev.date) - off }))
    }
  }), [rows, aligned])

  let lo, hi
  if (aligned) {
    lo = Math.min(0, ...prepared.flatMap(p => p.eps.map(e => e.s)))
    hi = Math.max(365, ...prepared.flatMap(p => p.eps.map(e => e.e)))
  } else {
    lo = domain?.[0] ? toDay(domain[0]) : Math.min(...prepared.flatMap(p => p.eps.map(e => e.s)))
    hi = domain?.[1] ? toDay(domain[1]) : Math.max(...prepared.flatMap(p => p.eps.map(e => e.e)))
  }
  if (!(hi > lo)) hi = lo + 365
  const xs = d => m.l + ((d - lo) / (hi - lo)) * iw

  const ticks = []
  if (aligned) {
    const stepY = (hi - lo) / 365 > 8 ? 2 : 1
    for (let y = Math.ceil(lo / 365); y * 365 <= hi; y += stepY) ticks.push({ d: y * 365, label: y === 0 ? 'First AP' : `${y > 0 ? '+' : ''}${y}y` })
  } else {
    const y0 = new Date(lo * DAY).getUTCFullYear() + 1, y1 = new Date(hi * DAY).getUTCFullYear()
    const stepY = y1 - y0 > 10 ? 2 : 1
    for (let y = y0; y <= y1; y += stepY) ticks.push({ d: Date.UTC(y, 0, 1) / DAY, label: String(y) })
  }

  let y = m.t
  const placed = prepared.map(p => { const top = y; y += p.h + 4; return { ...p, top } })
  const height = y + 6
  const local = e => {
    const rr = ref.current.getBoundingClientRect()
    return { x: e.clientX - rr.left, y: e.clientY - rr.top }
  }

  return (
    <div ref={ref} className="chart chart-scroll" style={{ position: 'relative' }}>
      <svg width={w} height={height} role="img" aria-label="Individual patient medication timelines"
           onMouseLeave={() => setHover(null)}>
        {ticks.map(t => (
          <g key={t.d}>
            <line x1={xs(t.d)} x2={xs(t.d)} y1={m.t - 4} y2={height - 4}
                  className={aligned && t.d === 0 ? 'crosshair' : 'grid'} />
            <text x={xs(t.d)} y={12} className="axis" textAnchor="middle">{t.label}</text>
          </g>
        ))}
        {placed.map(p => (
          <g key={p.r.patientId} className="stack-row">
            <rect x={0} y={p.top - 2} width={w} height={p.h + 4} fill={hover?.row === p.r.patientId ? 'var(--surface-2)' : 'transparent'} />
            <text x={m.l - 8} y={p.top + p.h / 2} className="row-label" textAnchor="end" dominantBaseline="middle"
                  onClick={() => onOpen(p.r.patientId)} role="link" tabIndex={0}
                  onKeyDown={e => e.key === 'Enter' && onOpen(p.r.patientId)}>{p.r.patientId}</text>
            {p.poly.map((x, i) => (
              <rect key={'p' + i} x={xs(x.s)} y={p.top + p.h - 2} width={Math.max(2, xs(x.e) - xs(x.s))} height={2}
                    fill="#0b0b0b" opacity={0.75} />
            ))}
            {p.eps.map((e, i) => (
              <rect key={i} x={xs(e.s)} y={p.top + 10 + p.ln[i] * 6} width={Math.max(3, xs(e.e + 1) - xs(e.s))} height={4}
                    rx={2} fill={colorOf(e.conceptId)} stroke="var(--surface-1)" strokeWidth={0.5}
                    onMouseMove={ev => setHover({ ...local(ev), row: p.r.patientId, content: (
                      <><b>{e.name}</b><div className="muted">{p.r.patientId}</div>
                        <div>{fmtDate(e.start)} – {fmtDate(e.end)}</div>
                        {e.endReason && <div>Ended: {e.endReason.toLowerCase()}</div>}
                        {e.lastResponse && <div>Last response: {e.lastResponse.toLowerCase()}</div>}</>) })} />
            ))}
            {p.events.map((ev, i) => (
              <text key={'e' + i} x={xs(ev.d)} y={p.top + 8} textAnchor="middle" className="ev-mark"
                    fill={ev.type === 'TRS_CRITERIA' ? '#6250d6' : '#0b0b0b'}
                    onMouseMove={e => setHover({ ...local(e), row: p.r.patientId, content: (
                      <><b>{ev.type === 'TRS_CRITERIA' ? 'Treatment-resistance criteria met' : 'Treatment failure'}</b>
                        <div>{fmtDate(ev.date)}</div><div className="muted">{ev.description}</div></>) })}>
                {ev.type === 'TRS_CRITERIA' ? '◆' : '▼'}
              </text>
            ))}
            <rect x={m.l} y={p.top} width={iw} height={p.h} fill="transparent" pointerEvents="none" />
          </g>
        ))}
      </svg>
      <Tip tip={hover} width={w} />
    </div>
  )
}
