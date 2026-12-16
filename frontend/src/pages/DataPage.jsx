import { useEffect, useRef, useState } from 'react'
import { Link, useOutletContext } from 'react-router-dom'
import { api, download } from '../api'
import { useApi, usePolling } from '../hooks'
import { Badge, Card, ConfirmButton, ErrorBox, Spinner } from '../components/ui'
import { fmtDateTime } from '../format'
import { can } from './ProjectShell'
import DatabaseImport from '../components/DatabaseImport'
import { ImportButton, ImportModeChoice } from '../components/ImportMode'
import { useDictionaryFeatures } from './Dictionary'

// One label per job: while it runs, what it is doing; otherwise how it ended.
const RUNNING_LABEL = {
  UPLOADED: 'starting', PARSING: 'reading file', QUEUEING: 'queueing notes', INDEXING: 'indexing', EXTRACTING: 'extracting',
}
function statusLabel(j) {
  if (j.status === 'RUNNING') return RUNNING_LABEL[j.phase] || 'running'
  return j.status === 'COMPLETED_WITH_ERRORS' ? 'completed with errors' : j.status.toLowerCase()
}

const STATUS_TONE = {
  COMPLETED: 'green', COMPLETED_WITH_ERRORS: 'amber', FAILED: 'red', RUNNING: 'blue', QUEUED: 'neutral',
  PAUSED: 'amber', CANCELLED: 'neutral',
}

export default function DataPage() {
  const { project } = useOutletContext()
  const base = `/projects/${project.id}`
  const jobs = useApi(`${base}/jobs`)
  const stats = useApi(`${base}/stats`)
  const extraction = useApi(`${base}/extraction-summary`)
  const running = jobs.data?.some(j => j.status === 'RUNNING' || j.status === 'QUEUED')
  const analyst = can(project, 'ANALYST')
  const features = useDictionaryFeatures()
  const releases = useApi(features.mappingsEnabled && project.dictionaryVersion ? '/dictionary/releases' : null, [features.mappingsEnabled])
  const release = releases.data?.find(r => r.version === project.dictionaryVersion)
  const mapSystems = release ? [...release.openSystems, ...release.localSystems] : []
  const [mapTo, setMapTo] = useState('')
  const [acting, setActing] = useState(null)
  const [actionError, setActionError] = useState(null)
  async function act(job, action) {
    setActing(job.id); setActionError(null)
    try {
      await api(`${base}/jobs/${job.id}/${action}`, { method: 'POST' })
      jobs.reload(true); stats.reload(true)
    } catch (e) {
      setActionError(e)
    } finally {
      setActing(null)
    }
  }
  const pending = (stats.data?.pendingNotes || 0) > 0
  // Jobs refresh every 2 s; the project counts (several OpenSearch queries) every 3rd time. Each refresh waits for
  // the previous one, so a busy server during a big import slows the updates down instead of freezing them.
  const tick = useRef(0)
  usePolling(async () => {
    tick.current += 1
    await Promise.all([jobs.reload(true), tick.current % 3 === 0 ? stats.reload(true) : null,
                       tick.current % 6 === 0 ? extraction.reload(true) : null])
  }, 2000, running || pending)
  // one last refresh when the work finishes, so the final counts are shown
  const wasActive = useRef(false)
  useEffect(() => {
    if (wasActive.current && !running && !pending) { jobs.reload(true); stats.reload(true); extraction.reload(true) }
    wasActive.current = running || pending
  }, [running, pending])
  const [error, setError] = useState(null)

  const reprocess = async () => {
    try { await api(`${base}/reprocess`, { method: 'POST' }); jobs.reload() } catch (e) { setError(e) }
  }
  const reprocessRetry = async () => {
    try { await api(`${base}/reprocess?only=retry`, { method: 'POST' }); jobs.reload() } catch (e) { setError(e) }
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
          {stats.data.pausedNotes > 0 && <span><Badge tone="amber">{stats.data.pausedNotes} paused</Badge></span>}
          {stats.data.cancelledNotes > 0 && <span title="Cancelled before extraction; re-run extraction to process them">
            <Badge tone="neutral">{stats.data.cancelledNotes} not extracted (cancelled)</Badge></span>}
        </div>
      )}
      {extraction.data?.extractors?.length > 0 && <ExtractionStatus summary={extraction.data} failedNotes={stats.data?.failedNotes || 0}
        documentsLink={`/projects/${project.id}/documents?status=RETRY`}
        onRetry={can(project, 'OWNER') && !running && !pending ? reprocessRetry : null} />}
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
        {actionError && <ErrorBox error={actionError} />}
        {!jobs.data ? <Spinner /> : jobs.data.length === 0 ? <p className="muted">No uploads yet.</p> : (
          <div className="table-scroll">
            <table className="table">
              <thead><tr><th>Started</th><th>Type</th><th>File</th><th>Status</th><th>Progress</th><th>Details</th>{analyst && <th />}</tr></thead>
              <tbody>
                {jobs.data.map(j => {
                  const of = j.totalRecords || j.submitted || 0
                  // a note delivered twice can be counted twice: never show more done than there is
                  const done = of ? Math.min(of, j.processed + j.failed) : j.processed + j.failed
                  // until the whole file has been read the total is not known: show what has been queued so far
                  const reading = !j.totalRecords && (j.status === 'RUNNING' || j.status === 'PAUSED')
                    && ['UPLOADED', 'PARSING', 'QUEUEING'].includes(j.phase)
                  const pctDone = j.status === 'COMPLETED' ? 100 : of ? Math.min(100, Math.round((100 * done) / of)) : 0
                  return (
                    <tr key={j.id}>
                      <td className="nowrap">{fmtDateTime(j.createdAt)}<div className="muted small">{j.createdBy}</div></td>
                      <td>{jobType(j)}</td>
                      <td className="small">{j.fileName || '–'}</td>
                      <td className="nowrap"><Badge tone={STATUS_TONE[j.status]}>{statusLabel(j)}</Badge></td>
                      <td style={{ minWidth: 160 }}>
                        <div className="progress" role="progressbar" aria-valuenow={pctDone} aria-valuemin="0" aria-valuemax="100">
                          <span style={{ width: `${pctDone}%` }} />
                        </div>
                        <div className="muted small">{done.toLocaleString('en-GB')} / {of.toLocaleString('en-GB')}
                          {reading && <> queued so far · {j.phase === 'QUEUEING' ? 'still queueing' : 'still reading'}</>}
                          {j.failed > 0 && <> · {j.failed.toLocaleString('en-GB')} failed</>}
                          {j.rejectedRows > 0 && <> · {j.rejectedRows.toLocaleString('en-GB')} rejected</>}</div>
                      </td>
                      <td className="small">{j.message}</td>
                      {analyst && <td className="nowrap">
                        {(j.status === 'RUNNING' || j.status === 'QUEUED') &&
                          <button className="btn btn-ghost btn-sm" disabled={acting === j.id} onClick={() => act(j, 'pause')}
                                  title="Stop reading and hold back the notes not yet extracted">Pause</button>}
                        {j.status === 'PAUSED' &&
                          <button className="btn btn-sm" disabled={acting === j.id} onClick={() => act(j, 'resume')}
                                  title="Carry on reading and put the held-back notes back in the queue">Resume</button>}
                        {(j.status === 'RUNNING' || j.status === 'QUEUED' || j.status === 'PAUSED') &&
                          <ConfirmButton className="btn btn-ghost btn-sm" confirmText="Cancel job" keepText="Keep"
                                         onConfirm={() => act(j, 'cancel')}>Cancel</ConfirmButton>}
                      </td>}
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
        )}
      </Card>
      <Card title="Research-ready exports" subtitle="CSV files derived from the current scope and settings. Exports are audited.">
        {features.mappingsEnabled && (
          <div className="export-options small">
            {project.dictionaryVersion ? <>
              <label>Add mapped codes{' '}
                <select value={mapTo} onChange={e => setMapTo(e.target.value)} aria-label="Map to">
                  <option value="">None</option>
                  {mapSystems.map(sys => <option key={sys} value={sys}>{sys}</option>)}
                </select>
              </label>
              <span className="muted">from dictionary release {project.dictionaryVersion}; a mapped export comes as a .zip with a manifest, and its existing columns are unchanged.</span>
            </> : <span className="muted">Choose a dictionary release in Settings to add mapped codes to exports.</span>}
          </div>
        )}
        <ul className="export-list">
          {exports.map(([kind, title, desc]) => (
            <li key={kind}>
              <div><b>{title}</b><div className="muted small">{desc}</div></div>
              <button className="btn btn-ghost btn-sm" onClick={() => (mapTo
                ? download(`${base}/export/${kind}.csv?map=${mapTo}`, `project-${project.id}-${kind}-${mapTo.toLowerCase()}.zip`)
                : download(`${base}/export/${kind}.csv`, `project-${project.id}-${kind}.csv`)).catch(setError)}>{mapTo ? 'Download .zip' : 'Download CSV'}</button>
            </li>
          ))}
          {features.fhirExportEnabled && (
            <li>
              <div><b>FHIR R4 (NDJSON)</b><div className="muted small">Every patient's medication statements, adverse events, observations and their provenance; notes appear by ID and date only, never their text</div></div>
              <button className="btn btn-ghost btn-sm" onClick={() =>
                download(`${base}/export/fhir.ndjson`, `project-${project.id}-fhir.ndjson`).catch(setError)}>Download NDJSON</button>
            </li>
          )}
        </ul>
      </Card>
    </div>
  )
}

const TYPE_NAMES = { RULES: 'Rules', MEDSPACY: 'medSpaCy', LLM: 'LLM', HYBRID: 'Hybrid' }

/** Notes read and mentions found by each extractor, and what needs attention (from /extraction-summary). */
/** "notes", "medications", "reprocess (all notes)" or "reprocess (failed or fallback)". */
function jobType(j) {
  if (j.type !== 'REPROCESS') return j.type.toLowerCase()
  return j.selection === 'RETRY' ? 'reprocess (failed or fallback)' : 'reprocess (all notes)'
}

function ExtractionStatus({ summary, failedNotes, onRetry, documentsLink }) {
  const n = v => v.toLocaleString('en-GB')
  const fallbackNotes = summary.extractors.filter(r => r.fallback).reduce((t, r) => t + r.notes, 0)
  const retry = fallbackNotes + failedNotes
  const what = [fallbackNotes > 0 && `${n(fallbackNotes)} fallback`, failedNotes > 0 && `${n(failedNotes)} failed`].filter(Boolean).join(', ')
  return (
    <Card title="Extraction" subtitle="Notes read and mentions found by each extractor, as recorded on them">
      <div className="table-scroll">
        <table className="table">
          <thead><tr><th>Extractor</th><th>Type</th><th className="num">Notes</th><th className="num">Mentions</th></tr></thead>
          <tbody>
            {summary.extractors.map(r => (
              <tr key={r.extractor}>
                <td><code>{r.extractor}</code></td>
                <td>{TYPE_NAMES[r.type] || r.type}{r.fallback && <> <Badge tone="amber">Fallback</Badge></>}</td>
                <td className="num">{n(r.notes)}</td>
                <td className="num">{n(r.mentions)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {summary.warnings.length > 0 && (
        <ul className="warnings">
          {summary.warnings.map((w, i) => <li key={i}>{w.message}</li>)}
        </ul>
      )}
      {retry > 0 && (
        <div className="row-actions">
          <Link className="btn btn-ghost btn-sm" to={documentsLink}>View {retry === 1 ? 'this note' : `these ${n(retry)} notes`}</Link>
          {onRetry && <ConfirmButton onConfirm={onRetry} className="btn btn-sm"
            confirmText={`Re-extract the ${n(retry)} note${retry === 1 ? '' : 's'}: their mentions are replaced when extraction succeeds`}>
            Re-extract {retry === 1 ? '1 note' : `${n(retry)} notes`}
          </ConfirmButton>}
          <span className="muted small">{what}{onRetry && '; check the extractor is working before re-extracting'}.</span>
        </div>
      )}
    </Card>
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
        <input ref={input} type="file" accept=".csv,text/csv,.zip,.gz,application/zip,application/gzip" hidden onChange={e => setFile(e.target.files[0])} />
        {file ? <><b>{file.name}</b><span className="muted small">{file.size < 1024 ? `${file.size} bytes` : `${(file.size / 1024).toFixed(0)} KB`}</span></>
          : <><b>Drop a CSV file here</b><span className="muted small">or click to choose; a large CSV can be zipped (.zip or .csv.gz)</span></>}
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
