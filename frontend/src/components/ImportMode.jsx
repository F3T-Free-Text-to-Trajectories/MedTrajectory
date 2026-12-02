import { useState } from 'react'

/**
 * Replace / Append choice shared by CSV uploads and database imports.
 * @param existing how many rows of this kind the project already has
 * @param noun     plural noun for the rows, e.g. "notes"
 */
export function ImportModeChoice({ mode, onChange, existing, noun, name }) {
  const n = (existing ?? 0).toLocaleString('en-GB')
  return (
    <fieldset className="mode-choice">
      <legend className="sr-only">What happens to existing {noun}</legend>
      <label className="check">
        <input type="radio" name={name} checked={mode === 'REPLACE'} onChange={() => onChange('REPLACE')} />
        <span><b>Replace</b> <span className="muted small">
          {existing ? `the project's ${n} ${noun} become exactly what this import contains` : `the import becomes the project's ${noun}`}
        </span></span>
      </label>
      <label className="check">
        <input type="radio" name={name} checked={mode === 'APPEND'} onChange={() => onChange('APPEND')} />
        <span><b>Append</b> <span className="muted small">add to existing {noun}; rows with an existing ID overwrite it</span></span>
      </label>
    </fieldset>
  )
}

/**
 * Primary action that asks for confirmation before replacing existing data.
 */
export function ImportButton({ mode, existing, noun, disabled, busy, label, busyLabel, onRun }) {
  const [asking, setAsking] = useState(false)
  const needsConfirm = mode === 'REPLACE' && existing > 0
  if (asking) {
    return (
      <span className="confirm">
        <span className="small">Replace all {existing.toLocaleString('en-GB')} {noun}? {noun === 'notes' ? 'Their extracted mentions are removed too. ' : ''}Existing data is kept if the import fails.</span>
        <button className="btn btn-danger" onClick={() => { setAsking(false); onRun() }}>Replace {noun}</button>
        <button className="btn btn-ghost" onClick={() => setAsking(false)}>Cancel</button>
      </span>
    )
  }
  return (
    <button className="btn btn-primary" disabled={disabled || busy}
            onClick={() => (needsConfirm ? setAsking(true) : onRun())}>
      {busy ? busyLabel : label}
    </button>
  )
}
