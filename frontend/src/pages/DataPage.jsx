import { useRef, useState } from 'react'
import { useOutletContext } from 'react-router-dom'
import { api, download } from '../api'
import { useApi, useInterval } from '../hooks'
import { Badge, Card, ConfirmButton, ErrorBox, Spinner } from '../components/ui'
import { fmtDateTime } from '../format'
import { can } from './ProjectShell'
import DatabaseImport from '../components/DatabaseImport'
import { ImportButton, ImportModeChoice } from '../components/ImportMode'

const STATUS_TONE = { COMPLETED: 'green', COMPLETED_WITH_ERRORS: 'amber', FAILED: 'red', RUNNING: 'blue', QUEUED: 'neutral' }

export default function DataPage() {
  const { project } = useOutletContext()
  const base = `/projects/${project.id}`
  const jobs = useApi(`${base}/jobs`)
  const stats = useApi(`${base}/stats`)
  const running = jobs.data?.some(j => j.status === 'RUNNING' || j.status === 'QUEUED')
  useInterval(() => { jobs.reload(true); stats.reload(true) }, 2000, running)
  const [error, setError] = useState(null)

  const reprocess = async () => {
    try { await api(`${base}/reprocess`, { method: 'POST' }); jobs.reload() } catch (e) { setError(e) }
  }

  const exports = [
    ['episodes', 'Medication episodes', 'One row per exposure episode with dates, doses, responses and side effects'],
    ['patterns', 'Treatment patterns', 'Switches, treatment failures, treatment-resistance criteria, clozapine starts'],
    ['polypharmacy', 'Polypharmacy periods', 'Concurrent antipsychotic and psychotropic use'],
    ['patients', 'Patient-level metrics', 'Trials, first-line agent, clozapine timing'],
    ['mentions', 'Extracted mentions', 'Every extracted mention with attributes and offsets (no note text)']
  ]

  return (
    <div className="stack">
      {stats.data && (
        <div className="stats-inline small">
          <span><b>{stats.data.notes.toLocaleString('en-GB')}</b> notes</span>
          <span><b>{stats.data.patients.toLocaleString('en-GB')}</b> patients</span>
          <span><b>{stats.data.medicationRecords.toLocaleString('en-GB')}</b> medication records
            {stats.data.unmappedMedicationRecords > 0 && <> ({stats.data.unmappedMedicationRecords} unmapped)</>}</span>
          <span><b>{stats.data.mentions.toLocaleString('en-GB')}</b> extracted mentions</span>
          {stats.data.pendingNotes > 0 && <span><Badge tone="amber">{stats.data.pendingNotes} pending</Badge></span>}
          {stats.data.failedNotes > 0 && <span><Badge tone="red">{stats.data.failedNotes} failed</Badge></span>}
        </div>
      )}
      <div className="grid-2">
        <Upload title="Clinical notes" path={`${base}/uploads/notes`} onDone={() => { jobs.reload(); stats.reload(true) }}
                noun="notes" existing={stats.data?.notes}
                columns={['note_id', 'patient_id', 'date', 'note_type (optional)', 'text']}
                help="Each note is stored in OpenSearch and queued on Kafka for medication extraction." />
        <Upload title="Structured medication records" path={`${base}/uploads/medications`} onDone={() => { jobs.reload(); stats.reload(true) }}
                noun="medication records" existing={stats.data?.medicationRecords}
                columns={['record_id', 'patient_id', 'medication', 'date', 'dose (optional)']}
                help="Drug names are normalised to the medication ontology (brand names and strengths are handled)." />
      </div>
      <DatabaseImport base={base} onStarted={() => { jobs.reload(); stats.reload(true) }}
                      existing={{ NOTES: stats.data?.notes, MEDICATIONS: stats.data?.medicationRecords }} />
      <ErrorBox error={error} />
      <Card title="Pipeline jobs" subtitle="Progress is reported by the extraction workers through Kafka"
            actions={can(project, 'OWNER') && (
              <ConfirmButton onConfirm={reprocess} confirmText="Re-run extraction on all notes" className="btn btn-ghost btn-sm">
                Re-run extraction
              </ConfirmButton>)}>
        {jobs.error && <ErrorBox error={jobs.error} />}
        {!jobs.data ? <Spinner /> : jobs.data.length === 0 ? <p className="muted">No uploads yet.</p> : (
          <div className="table-scroll">
            <table className="table">
              <thead><tr><th>Started</th><th>Type</th><th>File</th><th>Status</th><th>Progress</th><th>Details</th></tr></thead>
              <tbody>
                {jobs.data.map(j => {
                  const done = j.processed + j.failed
                  const pctDone = j.totalRecords ? Math.min(100, Math.round((100 * done) / j.totalRecords)) : (j.status === 'COMPLETED' ? 100 : 0)
                  return (
                    <tr key={j.id}>
                      <td className="nowrap">{fmtDateTime(j.createdAt)}<div className="muted small">{j.createdBy}</div></td>
                      <td>{j.type.toLowerCase()}</td>
                      <td className="small">{j.fileName || '–'}</td>
                      <td><Badge tone={STATUS_TONE[j.status]}>{j.status.replaceAll('_', ' ').toLowerCase()}</Badge>
                        <div className="muted small">{j.phase.toLowerCase()}</div></td>
                      <td style={{ minWidth: 160 }}>
                        <div className="progress" role="progressbar" aria-valuenow={pctDone} aria-valuemin="0" aria-valuemax="100">
                          <span style={{ width: `${pctDone}%` }} />
                        </div>
                        <div className="muted small">{done.toLocaleString('en-GB')} / {j.totalRecords.toLocaleString('en-GB')}
                          {j.failed > 0 && <> · {j.failed} failed</>}{j.rejectedRows > 0 && <> · {j.rejectedRows} rejected</>}</div>
                      </td>
                      <td className="small">{j.message}</td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
        )}
      </Card>
      <Card title="Research-ready exports" subtitle="CSV files derived from the current scope and settings. Exports are audited.">
        <ul className="export-list">
          {exports.map(([kind, title, desc]) => (
            <li key={kind}>
              <div><b>{title}</b><div className="muted small">{desc}</div></div>
              <button className="btn btn-ghost btn-sm" onClick={() =>
                download(`${base}/export/${kind}.csv`, `project-${project.id}-${kind}.csv`).catch(setError)}>Download CSV</button>
            </li>
          ))}
        </ul>
      </Card>
    </div>
  )
}

function Upload({ title, path, columns, help, onDone, noun, existing }) {
  const [mode, setMode] = useState('REPLACE')
  const input = useRef(null)
  const [file, setFile] = useState(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)
  const [dragging, setDragging] = useState(false)
  const submit = async () => {
    if (!file) return
    setBusy(true)
    setError(null)
    try {
      const form = new FormData()
      form.append('file', file)
      await api(`${path}?mode=${mode}`, { method: 'POST', form })
      setFile(null)
      if (input.current) input.current.value = ''
      onDone()
    } catch (e) { setError(e) } finally { setBusy(false) }
  }
  return (
    <Card title={`Upload ${title.toLowerCase()}`} subtitle={help}>
      <div className={`dropzone ${dragging ? 'dragging' : ''}`}
           onDragOver={e => { e.preventDefault(); setDragging(true) }}
           onDragLeave={() => setDragging(false)}
           onDrop={e => { e.preventDefault(); setDragging(false); setFile(e.dataTransfer.files[0]) }}
           onClick={() => input.current?.click()}>
        <input ref={input} type="file" accept=".csv,text/csv" hidden onChange={e => setFile(e.target.files[0])} />
        {file ? <><b>{file.name}</b><span className="muted small">{file.size < 1024 ? `${file.size} bytes` : `${(file.size / 1024).toFixed(0)} KB`}</span></>
          : <><b>Drop a CSV file here</b><span className="muted small">or click to choose</span></>}
      </div>
      <p className="small muted">Columns: {columns.map(c => <code key={c}>{c}</code>).reduce((a, b) => [a, ', ', b])}</p>
      <ImportModeChoice mode={mode} onChange={setMode} existing={existing} noun={noun} name={`mode-${noun}`} />
      <ErrorBox error={error} />
      <div className="row-actions">
        <ImportButton mode={mode} existing={existing} noun={noun} disabled={!file} busy={busy}
                      label="Upload" busyLabel="Uploading…" onRun={submit} />
      </div>
    </Card>
  )
}
