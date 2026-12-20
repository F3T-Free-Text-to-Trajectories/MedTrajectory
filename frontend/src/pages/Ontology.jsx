import { useMemo, useState } from 'react'
import { api } from '../api'
import { useAuth } from '../auth'
import { useApi } from '../hooks'
import { Badge, Card, Dialog, ErrorBox, Spinner, Swatch } from '../components/ui'
import { CLASS_LABELS, classColor, classLabel } from '../format'
import { ConceptsTab, MappingsTab, ReleasesTab, useDictionaryFeatures } from './Dictionary'
import { VocabularyTab } from './Vocabulary'

const EMPTY = { id: '', name: '', drugClass: 'ANTIPSYCHOTIC', subClass: '', atcCode: '', synonyms: '', active: true }

const TABS = [['medications', 'Medications'], ['side-effects', 'Side effects'], ['responses', 'Responses'], ['concepts', 'Concepts'],
  ['mappings', 'Mappings'], ['releases', 'Releases']]
const ALWAYS = ['medications', 'side-effects', 'responses', 'concepts']

export default function Ontology() {
  const features = useDictionaryFeatures()
  const [tab, setTab] = useState('medications')
  const tabs = TABS.filter(([k]) => features.mappingsEnabled || ALWAYS.includes(k))
  return (
    <div className="page">
      <div className="page-head">
        <div>
          <h1>Medication ontology</h1>
          <p className="muted">Shared catalogue of medications, side effects and outcomes. Each project selects its analysis scope from the medications;
            {features.mappingsEnabled ? ' concepts are mapped to open terminologies and released for reuse.' : ' every concept has a stable ID.'}</p>
        </div>
      </div>
      <nav className="tabs" aria-label="Ontology sections">
        {tabs.map(([k, label]) => (
          <a key={k} href={`#${k}`} className={tab === k ? 'active' : ''} aria-current={tab === k ? 'page' : undefined}
             onClick={e => { e.preventDefault(); setTab(k) }}>{label}</a>
        ))}
      </nav>
      {tab === 'medications' && <Medications />}
      {tab === 'side-effects' && <VocabularyTab kind="SIDE_EFFECT" />}
      {tab === 'responses' && <VocabularyTab kind="RESPONSE" />}
      {tab === 'concepts' && <ConceptsTab features={features} />}
      {tab === 'mappings' && features.mappingsEnabled && <MappingsTab />}
      {tab === 'releases' && features.mappingsEnabled && <ReleasesTab />}
    </div>
  )
}

function Medications() {
  const { user } = useAuth()
  const { data, error, reload } = useApi('/ontology')
  const [filter, setFilter] = useState('')
  const [cls, setCls] = useState('')
  const [editing, setEditing] = useState(null)

  const rows = useMemo(() => (data || []).filter(c =>
    (!cls || c.drugClass === cls) &&
    (!filter || [c.name, c.id, c.atcCode, ...c.synonyms].some(s => s && s.toLowerCase().includes(filter.toLowerCase())))), [data, filter, cls])

  return (
    <div className="stack">
      {user.admin && <div className="row-actions"><button className="btn btn-primary" onClick={() => setEditing({ ...EMPTY })}>Add medication</button></div>}
      {editing && <ConceptForm initial={editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); reload(true) }} />}
      <Card subtitle="Medications, therapeutic classes, ATC codes and the names used to find them in text.">
        <div className="filters">
          <input placeholder="Search name, brand or ATC code" value={filter} onChange={e => setFilter(e.target.value)} aria-label="Search ontology" />
          <select value={cls} onChange={e => setCls(e.target.value)} aria-label="Class">
            <option value="">All classes</option>
            {Object.entries(CLASS_LABELS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </select>
        </div>
        <ErrorBox error={error} />
        {!data ? <Spinner /> : (
          <div className="table-scroll">
            <table className="table">
              <thead><tr><th>Medication</th><th>Class</th><th>ATC</th><th>Synonyms and brand names</th><th>Status</th>{user.admin && <th />}</tr></thead>
              <tbody>
                {rows.map(c => (
                  <tr key={c.id}>
                    <td><b>{c.name}</b><div className="muted small">{c.id}</div></td>
                    <td><Swatch color={classColor(c.drugClass)} />{classLabel(c.drugClass)}{c.subClass && <div className="muted small">{c.subClass}</div>}</td>
                    <td><code>{c.atcCode || '–'}</code></td>
                    <td className="small">{c.synonyms.join(', ') || '–'}</td>
                    <td>{c.active ? <Badge tone="green">Active</Badge> : <Badge>Inactive</Badge>}</td>
                    {user.admin && <td className="num"><button className="btn btn-ghost btn-sm" onClick={() => setEditing({ ...c, synonyms: c.synonyms.join(', ') })}>Edit</button></td>}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>
    </div>
  )
}

function ConceptForm({ initial, onClose, onSaved }) {
  const isNew = !initial.id || initial.id === ''
  const [c, setC] = useState(initial)
  const [error, setError] = useState(null)
  const submit = async e => {
    e.preventDefault()
    const body = {
      ...c,
      id: isNew ? (c.id || null) : c.id,
      synonyms: c.synonyms.split(',').map(s => s.trim()).filter(Boolean)
    }
    try {
      await api(isNew ? '/ontology' : `/ontology/${c.id}`, { method: isNew ? 'POST' : 'PUT', body })
      onSaved()
    } catch (err) { setError(err) }
  }
  return (
    <Dialog title={isNew ? 'Add medication' : `Edit ${initial.name}`} onClose={onClose} wide>
      <form className="form form-grid" onSubmit={submit}>
        <label>Name<input value={c.name} onChange={e => setC({ ...c, name: e.target.value })} required /></label>
        {isNew && <label>Identifier (optional)<input value={c.id} placeholder="derived from name" pattern="[a-z0-9_-]{2,100}"
                                                     onChange={e => setC({ ...c, id: e.target.value })} /></label>}
        <label>Class
          <select value={c.drugClass} onChange={e => setC({ ...c, drugClass: e.target.value })}>
            {Object.entries(CLASS_LABELS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </select>
        </label>
        <label>Sub-class<input value={c.subClass || ''} onChange={e => setC({ ...c, subClass: e.target.value })} placeholder="e.g. Second generation" /></label>
        <label>ATC code<input value={c.atcCode || ''} onChange={e => setC({ ...c, atcCode: e.target.value })} placeholder="e.g. N05AH03" /></label>
        <label className="span-2">Synonyms and brand names (comma-separated)
          <input value={c.synonyms} onChange={e => setC({ ...c, synonyms: e.target.value })} placeholder="Zyprexa, olanzapine pamoate" />
        </label>
        <label className="check"><input type="checkbox" checked={c.active} onChange={e => setC({ ...c, active: e.target.checked })} />Active</label>
        <ErrorBox error={error} />
        <div className="row-actions span-2">
          <button className="btn btn-primary">{isNew ? 'Add medication' : 'Save changes'}</button>
          <button type="button" className="btn btn-ghost" onClick={onClose}>Cancel</button>
        </div>
      </form>
    </Dialog>
  )
}
