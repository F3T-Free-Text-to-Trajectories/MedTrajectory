import { useState } from 'react'
import { Link, useOutletContext, useParams } from 'react-router-dom'
import { useApi } from '../hooks'
import HighlightedText, { MentionTable } from '../components/HighlightedText'
import { Badge, Card, ErrorBox, Spinner, Swatch } from '../components/ui'
import { CLASS_COLORS, CLASS_LABELS, fmtDate } from '../format'

export default function DocumentView() {
  const { project } = useOutletContext()
  const { docId } = useParams()
  const { data, error } = useApi(`/projects/${project.id}/documents/${docId}`)
  const [active, setActive] = useState(null)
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
            actions={<Badge tone={n.extractionStatus === 'DONE' ? 'green' : n.extractionStatus === 'FAILED' ? 'red' : 'amber'}>{n.extractionStatus}</Badge>}>
        <div className="legend small">
          {Object.entries(CLASS_LABELS).map(([k, v]) => <span key={k}><Swatch color={CLASS_COLORS[k]} />{v}</span>)}
          <span><mark className="hl hl-se">side effect</mark></span>
          <span><mark className="hl hl-se-neg">negated</mark></span>
        </div>
        <HighlightedText text={data.text} mentions={data.mentions} activeIndex={active} onSelect={setActive} />
      </Card>
      <Card title="Extracted medication information" subtitle="Click a row or a highlight to link them">
        <div className="table-scroll"><MentionTable mentions={data.mentions} activeIndex={active} onSelect={setActive} /></div>
      </Card>
    </div>
  )
}
