import { useState } from 'react'
import { api } from '../api'
import { useApi } from '../hooks'
import { Badge, Card, ErrorBox } from './ui'
import { ImportButton, ImportModeChoice } from './ImportMode'

const TEMPLATES = {
  NOTES: `SELECT d.doc_id     AS note_id,
       d.patient_id AS patient_id,
       d.doc_date   AS date,
       d.doc_type   AS note_type,
       d.doc_text   AS text
FROM   clinical_documents d
WHERE  d.doc_date >= '2015-01-01'`,
  MEDICATIONS: `SELECT m.record_id    AS record_id,
       m.patient_id   AS patient_id,
       m.drug_name    AS medication,
       m.start_date   AS date,
       m.dose         AS dose
FROM   medication m
WHERE  m.start_date >= '2015-01-01'`
}

const FIELD_LABELS = { note_id: 'Note ID', record_id: 'Record ID', patient_id: 'Patient ID', date: 'Date', text: 'Note text', note_type: 'Note type', medication: 'Medication', dose: 'Dose' }

/** Pulls notes or medication records into the project from a registered database with a SELECT query. */
export default function DatabaseImport({ base, onStarted, existing = {} }) {
  const [mode, setMode] = useState('REPLACE')
  const sources = useApi(`${base}/datasources`)
  const [sourceId, setSourceId] = useState('')
  const [kind, setKind] = useState('NOTES')
  const [sql, setSql] = useState(TEMPLATES.NOTES)
  const [preview, setPreview] = useState(null)
  const [busy, setBusy] = useState(null)
  const [error, setError] = useState(null)
  const [started, setStarted] = useState(null)

  const selected = sourceId || (sources.data?.length === 1 ? String(sources.data[0].id) : '')
  const body = () => ({ dataSourceId: Number(selected), kind, sql, mode })
  const changeKind = k => {
    if (sql === TEMPLATES[kind]) setSql(TEMPLATES[k])
    setKind(k)
    setPreview(null)
  }
  const runPreview = async () => {
    setError(null); setStarted(null); setBusy('preview')
    try { setPreview(await api(`${base}/imports/preview`, { method: 'POST', body: body() })) }
    catch (e) { setPreview(null); setError(e) } finally { setBusy(null) }
  }
  const runImport = async () => {
    setError(null); setBusy('import')
    try {
      const job = await api(`${base}/imports`, { method: 'POST', body: body() })
      setStarted(job); setPreview(null); onStarted?.()
    } catch (e) { setError(e) } finally { setBusy(null) }
  }

  if (sources.data && sources.data.length === 0) {
    return (
      <Card title="Import from a database" subtitle="Pull notes or medication records directly with SQL">
        <p className="muted small">No database connections are available to this project. An administrator can register one
          (SQL Server, PostgreSQL, MySQL/MariaDB or Oracle) under <b>Admin → Databases</b> and grant it to this project.</p>
      </Card>
    )
  }
  const src = sources.data?.find(s => String(s.id) === selected)
  return (
    <Card title="Import from a database"
          subtitle="Pull notes or medication records directly with a read-only SELECT. Name your columns as below (aliases are fine); preview before importing.">
      <ErrorBox error={sources.error} />
      <div className="form">
        <div className="form-grid gap">
          <label>Connection
            <select value={selected} onChange={e => { setSourceId(e.target.value); setPreview(null) }}>
              <option value="">Choose…</option>
              {sources.data?.map(s => <option key={s.id} value={s.id}>{s.name}</option>)}
            </select>
            {src?.description && <span className="muted small">{src.description}</span>}
          </label>
          <label>Import as
            <select value={kind} onChange={e => changeKind(e.target.value)}>
              <option value="NOTES">Clinical notes (note_id, patient_id, date, note_type, text)</option>
              <option value="MEDICATIONS">Medication records (record_id, patient_id, medication, date, dose)</option>
            </select>
          </label>
        </div>
        <label>SQL query
          <textarea className="mono" rows={8} value={sql} spellCheck={false}
                    onChange={e => { setSql(e.target.value); setPreview(null) }} />
        </label>
        <ImportModeChoice mode={mode} onChange={setMode} existing={existing[kind]} noun={kind === 'NOTES' ? 'notes' : 'medication records'} name="db-mode" />
        <ErrorBox error={error} />
        <div className="row-actions">
          <button className="btn" disabled={!selected || !sql.trim() || busy} onClick={runPreview}>
            {busy === 'preview' ? 'Running preview…' : 'Preview'}
          </button>
          <ImportButton mode={mode} existing={existing[kind]} noun={kind === 'NOTES' ? 'notes' : 'medication records'}
                        disabled={!preview || preview.missing.length > 0 || !!busy} busy={busy === 'import'}
                        label="Import all rows" busyLabel="Starting…" onRun={runImport} />
          {started && <span className="small"><Badge tone="blue">Started</Badge> job {started.id.slice(0, 8)}: progress is shown under Pipeline jobs.</span>}
        </div>
      </div>
      {preview && (
        <div className="preview">
          <div className="mapping small">
            {Object.entries(preview.mapping).map(([f, c]) => (
              <span key={f}><span className="text-good">✓</span> {FIELD_LABELS[f] || f} ← <code>{c}</code></span>
            ))}
            {preview.missing.map(f => (
              <span key={f} className="text-bad">✕ {FIELD_LABELS[f] || f}: no matching column (alias one AS {f})</span>
            ))}
          </div>
          {preview.warnings?.length > 0 && (
            <ul className="warnings small">{preview.warnings.map(w => <li key={w}>{w}</li>)}</ul>
          )}
          <div className="table-scroll short">
            <table className="table table-compact">
              <thead><tr>{preview.columns.map(c => <th key={c}>{c}</th>)}</tr></thead>
              <tbody>
                {preview.rows.map((r, i) => (
                  <tr key={i}>{r.map((v, j) => <td key={j} className="cell-clip">{v}</td>)}</tr>
                ))}
              </tbody>
            </table>
          </div>
          <p className="muted small">
            {preview.rows.length === 0 ? 'The query returned no rows.'
              : `Showing the first ${preview.rows.length} row${preview.rows.length === 1 ? '' : 's'}${preview.truncated ? '; the import will read every row' : ''}.`}
          </p>
        </div>
      )}
    </Card>
  )
}
