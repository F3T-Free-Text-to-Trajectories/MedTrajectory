import { useCallback, useMemo, useRef, useState } from 'react'
import { useWidth } from '../hooks'

/**
 * Rotatable 3D "treatment landscape": one ribbon (an area standing upright) per drug, arranged in depth.
 * x = time, y = value, z = drug. Rendered as SVG with a small projection, so it needs no WebGL.
 *
 * Values may be null (suppressed or not computable): the ribbon breaks there instead of dropping to zero.
 *
 * @param x        time labels (one per column)
 * @param ticks    indices of x to label on the floor
 * @param series   [{ key, label, color, values }] — drawn back to front in the order given
 * @param format   value formatter
 * @param yMax     optional fixed maximum (e.g. 100 for percentages)
 * @param tipTitle (i) => heading for the hover tooltip
 * @param extra    optional (i) => tooltip footer
 */
export const VIEWS = {
  default: { yaw: -32, pitch: 24 },
  front: { yaw: 0, pitch: 0 },
  side: { yaw: -78, pitch: 12 },
  above: { yaw: 0, pitch: 72 }
}

const DEG = Math.PI / 180

/** Keeps drug labels that do not collide on screen (the hovered one always wins); the legend names the rest. */
function placeLabels(ribbons, activeKey) {
  const kept = []
  const sorted = [...ribbons].sort((a, b) => (b.s.key === activeKey) - (a.s.key === activeKey))
  for (const rb of sorted) {
    const [x, y] = rb.label
    const width = rb.s.label.length * 6.5
    const clash = kept.some(k => Math.abs(k.label[1] - y) < 13 && x < k.label[0] + k.s.label.length * 6.5 && k.label[0] < x + width)
    if (!clash) kept.push(rb)
  }
  return kept
}
const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v))

const niceMax = v => {
  if (v <= 0) return 1
  const p = Math.pow(10, Math.floor(Math.log10(v)))
  for (const m of [1, 2, 2.5, 5, 10]) if (m * p >= v) return m * p
  return 10 * p
}

export default function Landscape3D({ x, ticks, tickLabel = i => x[i], series, format = v => v, yMax, tipTitle = i => x[i],
                                      extra, ariaLabel, view, onViewChange, zoom = 1 }) {
  const [ref, width] = useWidth()
  const [hover, setHover] = useState(null)
  const drag = useRef(null)
  const w = Math.max(300, width)
  const h = Math.round(clamp(w * 0.6, 230, 560))

  // World box: x in [-W/2, W/2], y in [0, H], z in [-D/2, D/2] (+z is away from the viewer).
  const W = 2.4
  const H = 1
  const D = Math.max(0.9, Math.min(2.2, series.length * 0.28))
  const max = yMax ?? niceMax(Math.max(1, ...series.flatMap(s => s.values.filter(v => v != null))))

  const project = useMemo(() => {
    const camera = 12
    const rotate = (v, px, py, pz) => {
      const cy = Math.cos(v.yaw * DEG), sy = Math.sin(v.yaw * DEG)
      const cp = Math.cos(v.pitch * DEG), sp = Math.sin(v.pitch * DEG)
      const yy = py - H / 2
      const x1 = px * cy + pz * sy
      const z1 = -px * sy + pz * cy
      // positive pitch looks down from above: far points rise on screen
      const y2 = yy * cp + z1 * sp
      const z2 = -yy * sp + z1 * cp
      const s = camera / (camera + z2)
      return [x1 * s, -y2 * s, z2]
    }
    // The scene box plus room for axis and drug labels.
    const corners = []
    for (const cx of [-W / 2 - 0.15, W / 2 + 0.45]) for (const cy of [0, H]) for (const cz of [-D / 2 - 0.3, D / 2 + 0.15]) corners.push([cx, cy, cz])
    const bbox = v => {
      const pts = corners.map(c => rotate(v, ...c))
      const xs = pts.map(p => p[0]), ys = pts.map(p => p[1])
      return { x0: Math.min(...xs), x1: Math.max(...xs), y0: Math.min(...ys), y1: Math.max(...ys) }
    }
    // Size is fixed by the default view so rotating does not zoom; each view is re-centred.
    const ref0 = bbox(VIEWS.default)
    const scale = Math.min((w - 40) / (ref0.x1 - ref0.x0), (h - 30) / (ref0.y1 - ref0.y0)) * zoom
    const cur = bbox(view)
    const ox = w / 2 - ((cur.x0 + cur.x1) / 2) * scale
    const oy = h / 2 - ((cur.y0 + cur.y1) / 2) * scale
    return (px, py, pz) => {
      const r = rotate(view, px, py, pz)
      return [ox + r[0] * scale, oy + r[1] * scale, r[2]]
    }
  }, [view, w, h, D, zoom])

  const n = x.length
  const xw = i => (n <= 1 ? 0 : -W / 2 + (i * W) / (n - 1))
  const zw = si => (series.length <= 1 ? 0 : D / 2 - (si * D) / (series.length - 1)) // first series at the back
  const yw = v => (v / max) * H

  // Ribbons: each contiguous run of non-null values becomes one polygon.
  const ribbons = useMemo(() => series.map((s, si) => {
    const z = zw(si)
    const runs = []
    let run = null
    s.values.forEach((v, i) => {
      if (v == null) { run = null; return }
      if (!run) { run = []; runs.push(run) }
      run.push(i)
    })
    const polys = runs.map(r => {
      const top = r.map(i => project(xw(i), yw(s.values[i]), z))
      const base = [...r].reverse().map(i => project(xw(i), 0, z))
      const pts = [...top, ...base]
      return {
        fill: pts.map(p => `${p[0].toFixed(1)},${p[1].toFixed(1)}`).join(' '),
        line: top.map(p => `${p[0].toFixed(1)},${p[1].toFixed(1)}`).join(' '),
        cols: r
      }
    })
    const depth = project(0, H / 2, z)[2]
    const label = project(W / 2 + 0.06, 0, z)
    return { s, si, z, polys, depth, label }
  }), [series, project, max]) // eslint-disable-line react-hooks/exhaustive-deps

  const order = [...ribbons].sort((a, b) => b.depth - a.depth) // far to near

  // Frame: floor outline, time ticks on the front edge, value gridlines on the back wall.
  const zFront = -D / 2 - 0.12
  const zBack = D / 2 + 0.12
  const line = (a, b) => `M${a[0].toFixed(1)},${a[1].toFixed(1)}L${b[0].toFixed(1)},${b[1].toFixed(1)}`
  const floor = [
    project(-W / 2, 0, zFront), project(W / 2, 0, zFront), project(W / 2, 0, zBack), project(-W / 2, 0, zBack)
  ]
  const yTicks = [0, 0.25, 0.5, 0.75, 1].map(f => f * max)
  // Put the value axis on whichever side wall faces the viewer less, so it never sits in front of the ribbons.
  const wallX = view.yaw <= 0 ? -W / 2 : W / 2

  // Hover: nearest column on the hovered ribbon, by screen distance to its top points.
  const local = e => {
    const r = ref.current.getBoundingClientRect()
    return [e.clientX - r.left, e.clientY - r.top]
  }
  const onRibbonMove = (rb, e) => {
    if (drag.current?.moved) return
    const [mx, my] = local(e)
    let best = null
    for (const poly of rb.polys) {
      for (const i of poly.cols) {
        const p = project(xw(i), yw(rb.s.values[i]), rb.z)
        const d = (p[0] - mx) ** 2 + ((p[1] - my) * 0.3) ** 2
        if (!best || d < best.d) best = { d, i }
      }
    }
    if (best) setHover({ i: best.i, key: rb.s.key, x: mx, y: my })
  }

  // Drag to rotate (mouse, pen and touch through pointer events).
  const onPointerDown = e => {
    if (e.button !== undefined && e.button !== 0) return
    drag.current = { x: e.clientX, y: e.clientY, yaw: view.yaw, pitch: view.pitch, moved: false }
    e.currentTarget.setPointerCapture?.(e.pointerId)
  }
  const onPointerMove = e => {
    const d = drag.current
    if (!d) return
    const dx = e.clientX - d.x, dy = e.clientY - d.y
    if (Math.abs(dx) + Math.abs(dy) > 3) d.moved = true
    if (d.moved) {
      setHover(null)
      onViewChange({ yaw: clamp(d.yaw + dx * 0.4, -85, 85), pitch: clamp(d.pitch + dy * 0.3, -5, 85) })
    }
  }
  const onPointerUp = () => { drag.current = null }
  const onKeyDown = useCallback(e => {
    const step = e.shiftKey ? 15 : 5
    const moves = {
      ArrowLeft: { yaw: view.yaw - step }, ArrowRight: { yaw: view.yaw + step },
      ArrowUp: { pitch: view.pitch + step }, ArrowDown: { pitch: view.pitch - step }
    }
    if (!moves[e.key]) return
    e.preventDefault()
    const next = { ...view, ...moves[e.key] }
    onViewChange({ yaw: clamp(next.yaw, -85, 85), pitch: clamp(next.pitch, -5, 85) })
  }, [view, onViewChange])

  const hi = hover?.i
  const tipContent = hover && (
    <>
      <b>{tipTitle(hi)}</b>
      {series.map(s => ({ s, v: s.values[hi] }))
        .sort((a, b) => (b.v ?? -1) - (a.v ?? -1))
        .map(({ s, v }) => (
          <div key={s.key} className={`tip-row ${s.key === hover.key ? 'tip-active' : ''}`}>
            <span className="swatch swatch-line" style={{ background: s.color }} />
            <span className="tip-name">{s.label}</span>
            <span className="tip-val">{v == null ? (s.suppressedText ?? 'suppressed') : format(v)}</span>
          </div>
        ))}
      {extra && <div className="muted">{extra(hi)}</div>}
    </>
  )

  return (
    <div ref={ref} className="chart landscape" style={{ position: 'relative' }}>
      <svg width={w} height={h} role="img" aria-label={ariaLabel} tabIndex={0} onKeyDown={onKeyDown}
           onPointerDown={onPointerDown} onPointerMove={onPointerMove} onPointerUp={onPointerUp}
           onPointerCancel={onPointerUp} onMouseLeave={() => setHover(null)}
           style={{ cursor: drag.current?.moved ? 'grabbing' : 'grab', touchAction: 'pan-y' }}>
        <polygon points={floor.map(p => `${p[0]},${p[1]}`).join(' ')} className="l3-floor" />
        {yTicks.map(t => (
          <g key={t}>
            <path d={line(project(wallX, yw(t), zFront), project(wallX, yw(t), zBack))} className="grid" />
            <path d={line(project(-W / 2, yw(t), zBack), project(W / 2, yw(t), zBack))} className="grid" />
            {(() => { const p = project(wallX, yw(t), zBack); return (
              <text x={p[0] + (wallX < 0 ? -6 : 6)} y={p[1]} className="axis" dominantBaseline="middle"
                    textAnchor={wallX < 0 ? 'end' : 'start'}>{format(t)}</text>) })()}
          </g>
        ))}
        {ticks.map(i => {
          const a = project(xw(i), 0, zFront), b = project(xw(i), 0, zBack)
          return (
            <g key={i}>
              <path d={line(a, b)} className="grid" />
              <text x={a[0]} y={a[1] + 14} className="axis" textAnchor="middle">{tickLabel(i)}</text>
            </g>
          )
        })}
        {order.map(rb => {
          const active = hover?.key === rb.s.key
          const dim = hover && !active
          return (
            <g key={rb.s.key} onMouseMove={e => onRibbonMove(rb, e)} style={{ cursor: 'inherit' }}>
              {rb.polys.map((poly, k) => (
                <g key={k}>
                  <polygon points={poly.fill} fill={rb.s.color} fillOpacity={dim ? 0.22 : active ? 0.75 : 0.55}
                           stroke="var(--surface-1)" strokeWidth={0.75} />
                  <polyline points={poly.line} fill="none" stroke={rb.s.color} strokeWidth={2}
                            strokeLinejoin="round" strokeOpacity={dim ? 0.5 : 1} />
                </g>
              ))}
              {hi != null && rb.s.values[hi] != null && (() => {
                const top = project(xw(hi), yw(rb.s.values[hi]), rb.z), base = project(xw(hi), 0, rb.z)
                return (
                  <g pointerEvents="none">
                    <path d={line(base, top)} stroke="#0b0b0b" strokeOpacity={0.55} strokeWidth={1} />
                    <circle cx={top[0]} cy={top[1]} r={active ? 4.5 : 3} fill={rb.s.color} stroke="var(--surface-1)" strokeWidth={1.5} />
                  </g>
                )
              })()}
            </g>
          )
        })}
        {placeLabels(order, hover?.key).map(rb => {
          const active = hover?.key === rb.s.key
          return (
            <text key={rb.s.key} x={rb.label[0]} y={rb.label[1]} className={`l3-label ${active ? 'on' : ''}`}
                  dominantBaseline="middle" opacity={hover && !active ? 0.5 : 1}>{rb.s.label}</text>
          )
        })}
      </svg>
      {hover && (
        <div className="tl-tooltip" style={{ left: Math.max(0, Math.min(hover.x + 14, w - 290)), top: hover.y + 14 }}>
          {tipContent}
        </div>
      )}
    </div>
  )
}
