import { useEffect, useRef, useState } from 'react'
import { Link, useOutletContext, useParams } from 'react-router-dom'
import { download } from '../api'
import { useApi } from '../hooks'
import { useDictionaryFeatures } from './Dictionary'
import Timeline from '../components/Timeline'
import { LinkedNote } from '../components/HighlightedText'
import { Card, ErrorBox, Spinner, Stat, Swatch } from '../components/ui'
import { END_LABELS, PATTERN, REASON_LABELS, RESPONSE, classColor, daysBetween, fmtDate, fmtDays } from '../format'

export default function PatientTimeline() {
  const { project } = useOutletContext()
  const { patientId } = useParams()
  const base = `/projects/${project.id}`
  const { data, error } = useApi(`${base}/patients/${encodeURIComponent(patientId)}/trajectory`)
  const [docId, setDocId] = useState(null)
  const [mentionStart, setMentionStart] = useState(null)   // which mention in the open note is selected
  const openDocument = (id, start = null) => { setDocId(id); setMentionStart(start) }
  const features = useDictionaryFeatures()
  const [exportError, setExportError] = useState(null)

  if (error) return <ErrorBox error={error} />
  if (!data) return <Spinner label="Building trajectory…" />
  const tr = data.trajectory
  const m = tr.metrics
  const nameOf = id => tr.episodes.find(e => e.conceptId === id)?.conceptName || id

  return (
    <div className="stack">
      <div className="crumbs"><Link to={`${base}/patients`}>Patients</Link> / {patientId}</div>
      <div className="stats-row">
        <Stat label="Follow-up" value={tr.firstDate ? fmtDays(daysBetween(tr.firstDate, tr.lastDate)) : '–'}
              hint={`${fmtDate(tr.firstDate)} – ${fmtDate(tr.lastDate)}`} />
        <Stat label="Antipsychotics tried" value={m.antipsychoticTrials} hint={m.firstAntipsychotic ? `first: ${nameOf(m.firstAntipsychotic)}` : null} />
        <Stat label="Treatment failures" value={tr.patterns.filter(p => p.type.startsWith('FAILURE')).length} />
        <Stat label="Treatment-resistance criteria" value={m.trsCriteriaDate ? fmtDate(m.trsCriteriaDate) : 'Not met'} />
        <Stat label="Clozapine" value={m.clozapineStartDate ? fmtDate(m.clozapineStartDate) : 'Not started'}
              hint={m.clozapineDelayDays != null ? `${fmtDays(m.clozapineDelayDays)} after criteria met` :
                m.trialsBeforeClozapine != null ? `after ${m.trialsBeforeClozapine} prior trial(s)` : null} />
      </div>

      <Card title="Medication trajectory" subtitle="Hover any mark for details; click a note mention to show it in the source text."
            actions={features.fhirExportEnabled && <button className="btn btn-ghost btn-sm" title="This trajectory as a FHIR R4 Bundle (no note text)"
              onClick={() => download(`${base}/export/fhir/patient/${encodeURIComponent(patientId)}`, `${patientId}-fhir.json`).catch(setExportError)}>FHIR bundle</button>}>
        <ErrorBox error={exportError} />
        <Timeline trajectory={tr} onOpenDocument={openDocument} selectedDocId={docId} selectedStart={mentionStart} />
      </Card>

      {docId && <DocumentPanel projectId={project.id} docId={docId} focusStart={mentionStart}
                               onSelectMention={m => setMentionStart(m.start)} onClose={() => openDocument(null)} />}

      <div className="grid-2">
        <Card title="Treatment events">
          {tr.patterns.length === 0 ? <p className="muted small">No switches or treatment-failure events detected.</p> : (
            <ul className="event-list">
              {tr.patterns.map((p, i) => (
                <li key={i}>
                  <span className="event-diamond" style={{ background: PATTERN[p.type]?.color }} />
                  <div>
                    <div><b>{PATTERN[p.type]?.label}</b> <span className="muted small">{fmtDate(p.date)}</span></div>
                    <div className="small">{p.description}</div>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </Card>
        <Card title="Polypharmacy periods">
          {tr.polypharmacy.length === 0 ? <p className="muted small">No sustained concurrent use detected.</p> : (
            <table className="table compact">
              <thead><tr><th>Type</th><th>Period</th><th>Medications</th></tr></thead>
              <tbody>
                {tr.polypharmacy.map((p, i) => (
                  <tr key={i}>
                    <td>{p.type === 'ANTIPSYCHOTIC' ? 'Antipsychotic' : 'Psychotropic'}</td>
                    <td>{fmtDate(p.start)} – {fmtDate(p.end)}<div className="muted small">{fmtDays(daysBetween(p.start, p.end))}</div></td>
                    <td>{p.conceptNames.join(', ')}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </Card>
      </div>

      <Card title="Exposure episodes" subtitle="Table view of the timeline">
        <div className="table-scroll">
          <table className="table compact">
            <thead><tr><th>Medication</th><th>Start</th><th>End</th><th>Duration</th><th>Ended</th><th>Doses</th><th>Responses</th><th>Side effects</th><th className="num">Evidence</th></tr></thead>
            <tbody>
              {tr.episodes.map((e, i) => (
                <tr key={i}>
                  <td><Swatch color={classColor(e.drugClass)} />{e.conceptName}</td>
                  <td>{fmtDate(e.start)}{!e.startExplicit && <span className="muted small"> (inferred)</span>}</td>
                  <td>{fmtDate(e.end)}</td>
                  <td>{fmtDays(daysBetween(e.start, e.end))}</td>
                  <td>{END_LABELS[e.endReason]}{e.discontinuationReason && <div className="muted small">{REASON_LABELS[e.discontinuationReason]}</div>}</td>
                  <td className="small">{e.doses.join(', ') || '–'}</td>
                  <td className="small">{summariseResponses(e.responses)}</td>
                  <td className="small">{e.sideEffects.join(', ') || '–'}</td>
                  <td className="num small">{e.noteObservations} notes · {e.structuredObservations} records</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>

      <Card title={`Documents (${data.documents.length})`}>
        <div className="table-scroll short">
          <table className="table compact">
            <thead><tr><th>Date</th><th>Type</th><th className="num">Mentions</th><th /></tr></thead>
            <tbody>
              {data.documents.map(d => (
                <tr key={d.docId} className={d.docId === docId ? 'active' : ''}>
                  <td>{fmtDate(d.date)}</td><td>{d.noteType}</td><td className="num">{d.mentionCount ?? '–'}</td>
                  <td className="num"><button className="btn btn-ghost btn-sm" onClick={() => openDocument(d.docId)}>Open</button></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>
    </div>
  )
}

function summariseResponses(responses) {
  if (!responses.length) return '–'
  const counts = {}
  responses.forEach(r => { counts[r.response] = (counts[r.response] || 0) + 1 })
  return Object.entries(counts).map(([k, v]) => `${RESPONSE[k].short} ×${v}`).join(', ')
}

function DocumentPanel({ projectId, docId, focusStart, onSelectMention, onClose }) {
  const { data, error } = useApi(`/projects/${projectId}/documents/${docId}`)
  const ref = useRef(null)
  // Bring the note into view whenever a different document is opened.
  useEffect(() => {
    ref.current?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }, [docId])
  return (
    <div ref={ref} className="scroll-anchor">
    <Card title={data ? `${data.note.noteType} · ${fmtDate(data.note.date)}` : 'Source note'}
          subtitle={`${data?.note.sourceId ? `Note ID ${data.note.sourceId} · ` : ''}Extracted medications are highlighted in the source text`}
          actions={<>
            <Link className="btn btn-ghost btn-sm" to={`/projects/${projectId}/documents/${encodeURIComponent(docId)}`}>Open full view</Link>
            <button className="btn btn-ghost btn-sm" onClick={onClose} aria-label="Close">Close</button>
          </>}
          className="doc-panel">
      <ErrorBox error={error} />
      {!data ? <Spinner /> : (
        <LinkedNote key={docId} text={data.text} mentions={data.mentions} copies={data.copies} focusStart={focusStart}
                    onSelectMention={onSelectMention} />
      )}
    </Card>
    </div>
  )
}
