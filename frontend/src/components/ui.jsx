import { useEffect, useId, useRef, useState } from 'react'

export function Spinner({ label = 'Loading…' }) {
  return <div className="spinner" role="status"><span className="spinner-dot" />{label}</div>
}

export function ErrorBox({ error }) {
  if (!error) return null
  return <div className="alert alert-error" role="alert">{error.message || String(error)}</div>
}

export function Empty({ title, children }) {
  return (
    <div className="empty">
      <div className="empty-title">{title}</div>
      {children && <div className="muted">{children}</div>}
    </div>
  )
}

export function Card({ title, subtitle, actions, children, className = '' }) {
  return (
    <section className={`card ${className}`}>
      {(title || actions) && (
        <header className="card-head">
          <div>
            {title && <h2>{title}</h2>}
            {subtitle && <p className="muted small">{subtitle}</p>}
          </div>
          {actions && <div className="card-actions">{actions}</div>}
        </header>
      )}
      {children}
    </section>
  )
}

/**
 * A form or detail opened in front of the page, so the list behind it keeps its place. Uses the browser's modal
 * <dialog>: the keyboard stays inside it, Esc closes it, and on closing the cursor goes back to the button that opened
 * it. The cursor starts in the first field; a long form scrolls inside the dialog.
 */
export function Dialog({ title, onClose, children, wide = false }) {
  const ref = useRef(null)
  const titleId = useId()
  useEffect(() => {
    const d = ref.current
    const opener = document.activeElement
    if (!d.open) d.showModal()
    d.querySelector('.dialog-body input:not([type=hidden]):not([disabled]), .dialog-body select, .dialog-body textarea')
      ?.focus()
    return () => {
      if (d.open) d.close()
      if (opener && opener.isConnected) opener.focus({ preventScroll: true })
    }
  }, [])
  return (
    <dialog ref={ref} className={`dialog${wide ? ' dialog-wide' : ''}`} aria-labelledby={titleId}
            onCancel={e => { e.preventDefault(); onClose() }}>
      <header className="dialog-head">
        <h2 id={titleId}>{title}</h2>
        <button type="button" className="btn btn-ghost btn-sm" onClick={onClose}>Close</button>
      </header>
      <div className="dialog-body">{children}</div>
    </dialog>
  )
}

export function Stat({ label, value, hint, accent }) {
  return (
    <div className="stat" style={accent ? { borderTopColor: accent } : undefined}>
      <div className="stat-value">{value}</div>
      <div className="stat-label">{label}</div>
      {hint && <div className="stat-hint">{hint}</div>}
    </div>
  )
}

export function Badge({ children, tone = 'neutral', title }) {
  return <span className={`badge badge-${tone}`} title={title}>{children}</span>
}

export function Swatch({ color, shape = 'square' }) {
  return <span className={`swatch swatch-${shape}`} style={{ background: color }} aria-hidden="true" />
}

/** Button that asks for confirmation inline before running a destructive or expensive action. */
export function ConfirmButton({ onConfirm, children, confirmText = 'Confirm', className = 'btn', keepText = 'Cancel' }) {
  const [asking, setAsking] = useState(false)
  if (!asking) return <button className={className} onClick={() => setAsking(true)}>{children}</button>
  return (
    <span className="confirm">
      <button className="btn btn-danger" onClick={() => { setAsking(false); onConfirm() }}>{confirmText}</button>
      <button className="btn btn-ghost" onClick={() => setAsking(false)}>{keepText}</button>
    </span>
  )
}

export function Pager({ page, size, total, onPage }) {
  const pages = Math.max(1, Math.ceil(total / size))
  return (
    <div className="pager">
      <button className="btn btn-ghost" disabled={page <= 0} onClick={() => onPage(page - 1)}>← Previous</button>
      <span className="muted small">Page {page + 1} of {pages} · {total.toLocaleString('en-GB')} total</span>
      <button className="btn btn-ghost" disabled={page + 1 >= pages} onClick={() => onPage(page + 1)}>Next →</button>
    </div>
  )
}

/** Horizontal bar list for counts; suppressed counts render as "<k" with no bar. */
export function BarList({ rows, k, color = '#2a78d6', max, unit = 'patients', onSelect }) {
  const values = rows.map(r => (r.count?.value ?? (typeof r.count === 'number' ? r.count : 0)))
  const top = max ?? Math.max(1, ...values)
  if (!rows.length) return <p className="muted small">No data.</p>
  return (
    <ul className="barlist">
      {rows.map((r, i) => {
        const v = values[i]
        const suppressed = r.count?.suppressed
        return (
          <li key={r.key ?? r.label} className={onSelect ? 'clickable' : ''} onClick={onSelect ? () => onSelect(r) : undefined}
              title={suppressed ? `Fewer than ${k} ${unit} (suppressed)` : `${r.label}: ${v} ${unit}`}>
            <span className="barlist-label">{r.swatch && <Swatch color={r.swatch} />}{r.label}</span>
            <span className="barlist-track">
              {!suppressed && v > 0 && <span className="barlist-bar" style={{ width: `${(100 * v) / top}%`, background: r.color || color }} />}
            </span>
            <span className="barlist-value">{suppressed ? `<${k}` : v.toLocaleString('en-GB')}</span>
          </li>
        )
      })}
    </ul>
  )
}
