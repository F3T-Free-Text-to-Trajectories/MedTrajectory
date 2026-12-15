import { useState } from 'react'
import { Link, useOutletContext, useSearchParams } from 'react-router-dom'
import { useApi } from '../hooks'
import { Badge, Card, ErrorBox, Pager, Spinner } from '../components/ui'
import { fmtDate } from '../format'

const STATUS_TONE = { DONE: 'green', PENDING: 'amber', FAILED: 'red', FALLBACK: 'amber' }
const STATUS_LABELS = { DONE: 'Extracted', PENDING: 'Pending', FAILED: 'Failed', FALLBACK: 'Fallback' }
const STATUSES = { ...STATUS_LABELS, RETRY: 'Failed or fallback' }

/** A note read by a fallback is extracted, but shown as "Fallback" so it stands out. */
const statusOf = d => (d.extractionStatus === 'DONE' && d.fallback ? 'FALLBACK' : d.extractionStatus)

export default function Documents() {
  const { project } = useOutletContext()
  const [searchParams] = useSearchParams()
  const [form, setForm] = useState({ q: '', patientId: '', status: STATUSES[searchParams.get('status')] ? searchParams.get('status') : '' })
  const [filters, setFilters] = useState(form)
  const [page, setPage] = useState(0)
  const params = new URLSearchParams({ page, size: 25, ...filters })
  const { data, error, loading } = useApi(`/projects/${project.id}/documents?${params}`)

  return (
    <Card title="Documents" subtitle="Full-text search across the project's clinical notes">
      <form className="filters" onSubmit={e => { e.preventDefault(); setPage(0); setFilters(form) }}>
        <input placeholder="Search text, e.g. clozapine hypersalivation" value={form.q}
               onChange={e => setForm({ ...form, q: e.target.value })} aria-label="Search text" />
        <input placeholder="Patient ID" value={form.patientId}
               onChange={e => setForm({ ...form, patientId: e.target.value })} aria-label="Patient ID" />
        <select value={form.status} onChange={e => setForm({ ...form, status: e.target.value })} aria-label="Extraction status">
          <option value="">Any status</option>
          {Object.entries(STATUSES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
        </select>
        <button className="btn btn-primary">Search</button>
      </form>
      <ErrorBox error={error} />
      {loading && !data ? <Spinner /> : data && (
        <>
          <table className="table">
            <thead><tr><th>Date</th><th>Patient</th><th>Type</th><th>Excerpt</th><th>Status</th><th className="num">Mentions</th></tr></thead>
            <tbody>
              {data.items.map(d => (
                <tr key={d.docId}>
                  <td className="nowrap"><Link to={`/projects/${project.id}/documents/${encodeURIComponent(d.docId)}`}>{fmtDate(d.date)}</Link></td>
                  <td><Link to={`/projects/${project.id}/patients/${encodeURIComponent(d.patientId)}`}>{d.patientId}</Link></td>
                  <td>{d.noteType}</td>
                  <td className="small snippet" dangerouslySetInnerHTML={{ __html: sanitizeHighlight(d.snippet) || '<span class="muted">–</span>' }} />
                  <td><Badge tone={STATUS_TONE[statusOf(d)] || 'neutral'} title={d.extractor || undefined}>{STATUS_LABELS[statusOf(d)] || d.extractionStatus}</Badge>
                    {d.extractionStatus === 'FAILED' && d.error && <div className="muted small error-text" title={d.error}>{d.error}</div>}</td>
                  <td className="num">{d.mentionCount ?? '–'}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {data.items.length === 0 && <p className="muted">No documents match.</p>}
          <Pager page={page} size={25} total={data.total} onPage={setPage} />
        </>
      )}
    </Card>
  )
}

/** Escapes the snippet and re-enables only the <em> tags OpenSearch adds for highlights. */
function sanitizeHighlight(s) {
  if (!s) return ''
  const escaped = s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
  return escaped.replace(/&lt;em&gt;/g, '<em>').replace(/&lt;\/em&gt;/g, '</em>')
}
