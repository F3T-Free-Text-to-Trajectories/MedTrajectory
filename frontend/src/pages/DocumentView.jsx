import { Link, useOutletContext, useParams } from 'react-router-dom'
import { useApi } from '../hooks'
import { LinkedNote } from '../components/HighlightedText'
import { Badge, Card, ErrorBox, Spinner, Swatch } from '../components/ui'
import { CLASS_COLORS, CLASS_LABELS, fmtDate } from '../format'

export default function DocumentView() {
  const { project } = useOutletContext()
  const { docId } = useParams()
  const { data, error } = useApi(`/projects/${project.id}/documents/${docId}`)
  if (error) return <ErrorBox error={error} />
  if (!data) return <Spinner />
  const n = data.note
  return (
    <div className="stack">
      <div className="crumbs">
        <Link to={`/projects/${project.id}/documents`}>Documents</Link> /{' '}
        <Link to={`/projects/${project.id}/patients/${encodeURIComponent(n.patientId)}`}>{n.patientId}</Link> / {fmtDate(n.date)}
      </div>
      <Card title={`${n.noteType} · ${fmtDate(n.date)}`}
            subtitle={`Patient ${n.patientId}${n.sourceId ? ` · note ID ${n.sourceId}` : ''} · extracted by ${n.extractor || '–'}`}
            actions={<Badge tone={n.extractionStatus === 'FAILED' ? 'red' : n.extractionStatus !== 'DONE' || n.fallback ? 'amber' : 'green'}>
              {n.extractionStatus === 'DONE' ? (n.fallback ? 'Fallback' : 'Extracted') : n.extractionStatus === 'FAILED' ? 'Failed' : n.extractionStatus}</Badge>}>
        {n.extractionStatus === 'FAILED' && n.error && (
          <p className="warnings small">Extraction failed{n.mentionCount != null ? '; the mentions shown are from the last successful extraction' : ''}: <span className="error-text">{n.error}</span></p>
        )}
        <div className="legend small">
          {Object.entries(CLASS_LABELS).map(([k, v]) => <span key={k}><Swatch color={CLASS_COLORS[k]} />{v}</span>)}
          <span><mark className="hl hl-se">side effect</mark></span>
          <span><mark className="hl hl-se-neg">negated</mark></span>
        </div>
        <p className="muted small">Click a highlight or a row in the table to line the two up.</p>
        <LinkedNote text={data.text} mentions={data.mentions} copies={data.copies} />
      </Card>
    </div>
  )
}
