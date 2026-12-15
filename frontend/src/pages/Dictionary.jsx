import { useMemo, useState } from 'react'
import { api, download } from '../api'
import { useAuth } from '../auth'
import { useApi } from '../hooks'
import { Badge, Card, Empty, ErrorBox, Spinner } from '../components/ui'
import { fmtDateTime } from '../format'

// The concept dictionary (docs/CONCEPT-DICTIONARY.md): concepts, mappings to open terminologies, and releases.

const KIND_LABELS = { MEDICATION: 'Medication', SIDE_EFFECT: 'Side effect', OUTCOME: 'Outcome' }
const PREDICATES = {
  EXACT: ['exact', 'skos:exactMatch: the same meaning'],
  CLOSE: ['close', 'skos:closeMatch: near enough to use interchangeably in some analyses'],
  BROAD: ['broader', 'skos:broadMatch: the code is broader than the concept'],
  NARROW: ['narrower', 'skos:narrowMatch: the code is narrower than the concept'],
  RELATED: ['related', 'skos:relatedMatch: associated, not the same']
}
const STATUS_TONE = { PROPOSED: 'amber', APPROVED: 'green', REJECTED: 'red' }

export function useDictionaryFeatures() {
  return useApi('/dictionary/features').data || { mappingsEnabled: false, fhirExportEnabled: false }
}

function MappingBadge({ m }) {
  return (
    <Badge tone={STATUS_TONE[m.status]} title={`${PREDICATES[m.predicate]?.[1] || m.predicate} · ${m.status.toLowerCase()}`}>
      {m.code} · {PREDICATES[m.predicate]?.[0] || m.predicate}
    </Badge>
  )
}

/** Every concept, read-only: generated from the code and the medication list, never renamed. */
export function ConceptsTab({ features }) {
  const { data, error } = useApi('/dictionary/concepts')
  const [kind, setKind] = useState('')
  const [q, setQ] = useState('')
  const rows = useMemo(() => (data || []).filter(c => (!kind || c.kind === kind) &&
    (!q || [c.id, c.label, ...c.mappings.map(m => m.code)].some(s => s && s.toLowerCase().includes(q.toLowerCase())))), [data, kind, q])
  return (
    <Card subtitle="Medications, side effects and outcome values as MedTrajectory records them. IDs are stable: a concept is deprecated, never renamed.">
      <div className="filters">
        <input placeholder="Search label, ID or code" value={q} onChange={e => setQ(e.target.value)} aria-label="Search concepts" />
        <select value={kind} onChange={e => setKind(e.target.value)} aria-label="Kind">
          <option value="">All kinds</option>
          {Object.entries(KIND_LABELS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
        </select>
        {data && <span className="muted small">{rows.length} of {data.length}</span>}
      </div>
      <ErrorBox error={error} />
      {!data ? <Spinner /> : (
        <div className="table-scroll">
          <table className="table">
            <thead><tr><th>Concept</th><th>Kind</th>{features.mappingsEnabled && <th>Mappings</th>}<th>Status</th><th>First release</th></tr></thead>
            <tbody>
              {rows.map(c => (
                <tr key={c.id}>
                  <td><b>{c.label}</b><div className="muted small"><code>{c.id}</code></div></td>
                  <td>{KIND_LABELS[c.kind]}{c.valueSet && <div className="muted small">{c.valueSet}</div>}</td>
                  {features.mappingsEnabled && <td>{c.mappings.length ? <div className="badges">{c.mappings.map(m => <MappingBadge key={m.id} m={m} />)}</div> : <span className="muted">–</span>}</td>}
                  <td>{c.status === 'ACTIVE' ? <Badge tone="green">Active</Badge> : <Badge>Deprecated{c.replacedBy ? ` → ${c.replacedBy}` : ''}</Badge>}</td>
                  <td className="small">{c.addedIn || <span className="muted">not yet released</span>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  )
}

/** Terminology packs, proposed mappings and their review. */
export function MappingsTab() {
  const { user } = useAuth()
  const systems = useApi('/dictionary/systems')
  const [status, setStatus] = useState('PROPOSED')
  const [system, setSystem] = useState('')
  const mappings = useApi(`/dictionary/mappings?status=${status}&system=${system}`)
  const [error, setError] = useState(null)
  const [msg, setMsg] = useState(null)
  const reviewer = user.mappingReviewer
  const reloadAll = () => { systems.reload(true); mappings.reload(true) }

  const review = async (m, decision, predicate) => {
    setError(null)
    try {
      await api(`/dictionary/mappings/${m.id}/review`, { method: 'POST', body: { decision, predicate } })
      mappings.reload(true)
    } catch (err) { setError(err) }
  }

  return (
    <div className="stack">
      <Card title="Terminologies" subtitle="Each site loads its own download of each terminology; no terminology content is kept in MedTrajectory's code.">
        <ErrorBox error={systems.error} />
        {!systems.data ? <Spinner /> : (
          <div className="table-scroll">
            <table className="table">
              <thead><tr><th>Terminology</th><th>Maps</th><th>Licence</th><th>Loaded</th>{user.admin && <th />}</tr></thead>
              <tbody>
                {systems.data.map(s => (
                  <tr key={s.id}>
                    <td><b>{s.id}</b><div className="muted small">{s.name}</div></td>
                    <td>{KIND_LABELS[s.appliesTo]}</td>
                    <td className="small">{s.open ? <Badge tone="green">Open</Badge> : <Badge tone="amber">Licensed</Badge>}<div className="muted">{s.licence}</div></td>
                    <td className="small">{s.loadedRelease ? <>{s.loadedRelease}<div className="muted">{s.codeCount.toLocaleString('en-GB')} codes · {fmtDateTime(s.loadedAt)}</div></> : <span className="muted">not loaded</span>}</td>
                    {user.admin && <td className="num nowrap"><PackActions system={s} onDone={(text) => { setMsg(text); reloadAll() }} onError={setError} /></td>}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {msg && <p className="muted small">{msg}</p>}
      </Card>

      <Card title="Mappings" subtitle={reviewer ? 'Approve or reject each proposed mapping; only approved mappings go into a release.'
        : 'Mapping reviewers (clinician-researchers) approve or reject proposed mappings; only approved mappings go into a release.'}
        actions={(user.admin || reviewer) && systems.data && <AddMapping systems={systems.data} onAdded={() => mappings.reload(true)} />}>
        <div className="filters">
          <div className="segmented" role="group" aria-label="Status">
            {['PROPOSED', 'APPROVED', 'REJECTED', ''].map(s => (
              <button key={s || 'all'} className={status === s ? 'on' : ''} onClick={() => setStatus(s)}>{s ? s[0] + s.slice(1).toLowerCase() : 'All'}</button>
            ))}
          </div>
          <select value={system} onChange={e => setSystem(e.target.value)} aria-label="Terminology">
            <option value="">All terminologies</option>
            {(systems.data || []).map(s => <option key={s.id} value={s.id}>{s.id}</option>)}
          </select>
        </div>
        <ErrorBox error={mappings.error || error} />
        {!mappings.data ? <Spinner /> : mappings.data.length === 0 ? <Empty title="No mappings here">Load a terminology and propose mappings, or add one by hand.</Empty> : (
          <div className="table-scroll">
            <table className="table">
              <thead><tr><th>Concept</th><th>Match</th><th>Code</th><th>Status</th><th>By</th>{reviewer && <th />}</tr></thead>
              <tbody>
                {mappings.data.map(m => <MappingRow key={m.id} m={m} reviewer={reviewer} onReview={review} />)}
              </tbody>
            </table>
          </div>
        )}
      </Card>
    </div>
  )
}

function MappingRow({ m, reviewer, onReview }) {
  const [predicate, setPredicate] = useState(m.predicate)
  return (
    <tr>
      <td><b>{m.conceptLabel || m.conceptId}</b><div className="muted small"><code>{m.conceptId}</code></div></td>
      <td>
        {reviewer && m.status === 'PROPOSED'
          ? <select value={predicate} onChange={e => setPredicate(e.target.value)} aria-label="Match">
              {Object.entries(PREDICATES).map(([k, [label, title]]) => <option key={k} value={k} title={title}>{label}</option>)}
            </select>
          : <span title={PREDICATES[m.predicate]?.[1]}>{PREDICATES[m.predicate]?.[0]}</span>}
        <div className="muted small">{m.justification === 'LEXICAL' ? 'proposed by label match' : 'added by hand'}</div>
      </td>
      <td><code>{m.code}</code><div className="small">{m.codeLabel}</div><div className="muted small">{m.systemId} {m.systemRelease}</div></td>
      <td><Badge tone={STATUS_TONE[m.status]}>{m.status[0] + m.status.slice(1).toLowerCase()}</Badge>{m.comment && <div className="muted small">{m.comment}</div>}</td>
      <td className="small">{m.author}{m.reviewer && <div className="muted">reviewed by {m.reviewer}</div>}</td>
      {reviewer && <td className="num nowrap">
        {m.status !== 'APPROVED' && <button className="btn btn-ghost btn-sm" onClick={() => onReview(m, 'APPROVED', predicate)}>Approve</button>}
        {m.status !== 'REJECTED' && <button className="btn btn-ghost btn-sm" onClick={() => onReview(m, 'REJECTED')}>Reject</button>}
      </td>}
    </tr>
  )
}

function PackActions({ system, onDone, onError }) {
  const [open, setOpen] = useState(false)
  const [file, setFile] = useState(null)
  const [release, setRelease] = useState('')
  const [busy, setBusy] = useState(false)
  const load = async e => {
    e.preventDefault()
    if (!file) return
    setBusy(true)
    onError(null)
    const form = new FormData()
    form.append('file', file)
    try {
      const r = await api(`/dictionary/systems/${system.id}/pack${release ? `?release=${encodeURIComponent(release)}` : ''}`, { method: 'POST', form })
      setOpen(false)
      onDone(`Loaded ${r.codes.toLocaleString('en-GB')} ${system.id} codes (release ${r.system.loadedRelease}).`)
    } catch (err) { onError(err) } finally { setBusy(false) }
  }
  const propose = async () => {
    onError(null)
    try {
      const r = await api(`/dictionary/systems/${system.id}/propose`, { method: 'POST' })
      onDone(`${r.proposed} new ${system.id} mappings proposed for review.`)
    } catch (err) { onError(err) }
  }
  if (open) {
    return (
      <form className="inline-form" onSubmit={load}>
        <input type="file" accept=".obo,.gz,.xml,.tsv,.txt" onChange={e => setFile(e.target.files[0])} aria-label={`${system.id} file`} required />
        <input placeholder="Release (if not in the file)" value={release} onChange={e => setRelease(e.target.value)} aria-label="Release" />
        <button className="btn btn-primary btn-sm" disabled={busy}>{busy ? 'Loading…' : 'Load'}</button>
        <button type="button" className="btn btn-ghost btn-sm" onClick={() => setOpen(false)}>Cancel</button>
      </form>
    )
  }
  return (
    <>
      <button className="btn btn-ghost btn-sm" onClick={() => setOpen(true)} title="OBO (HPO, Mondo, ChEBI), dm+d VTM XML, or TSV with code and label columns">Load file</button>
      <button className="btn btn-ghost btn-sm" disabled={!system.loadedRelease} onClick={propose}>Propose mappings</button>
    </>
  )
}

function AddMapping({ systems, onAdded }) {
  const concepts = useApi('/dictionary/concepts')
  const [open, setOpen] = useState(false)
  const [m, setM] = useState({ conceptId: '', systemId: systems.find(s => s.loadedRelease)?.id || '', code: '', predicate: 'EXACT', comment: '' })
  const [q, setQ] = useState('')
  const [results, setResults] = useState([])
  const [error, setError] = useState(null)
  const sys = systems.find(s => s.id === m.systemId)
  const search = async () => {
    setError(null)
    try { setResults(await api(`/dictionary/systems/${m.systemId}/codes?q=${encodeURIComponent(q)}`)) } catch (err) { setError(err) }
  }
  const add = async e => {
    e.preventDefault()
    setError(null)
    try {
      await api('/dictionary/mappings', { method: 'POST', body: m })
      setOpen(false)
      setResults([])
      onAdded()
    } catch (err) { setError(err) }
  }
  if (!open) return <button className="btn btn-sm" onClick={() => setOpen(true)}>Add mapping</button>
  const choices = (concepts.data || []).filter(c => !sys || c.kind === sys.appliesTo)
  return (
    <div className="popover-form">
      <form className="form" onSubmit={add}>
        <label>Terminology
          <select value={m.systemId} onChange={e => setM({ ...m, systemId: e.target.value, code: '' })}>
            {systems.filter(s => s.loadedRelease).map(s => <option key={s.id} value={s.id}>{s.id}: {s.name}</option>)}
          </select>
        </label>
        <label>Concept
          <select value={m.conceptId} onChange={e => setM({ ...m, conceptId: e.target.value })} required>
            <option value="">Choose…</option>
            {choices.map(c => <option key={c.id} value={c.id}>{c.label} ({c.id})</option>)}
          </select>
        </label>
        <label>Find a code
          <span className="inline-form">
            <input value={q} onChange={e => setQ(e.target.value)} placeholder="label or code" />
            <button type="button" className="btn btn-sm" onClick={search} disabled={!q || !m.systemId}>Search</button>
          </span>
        </label>
        {results.length > 0 && (
          <ul className="pick-list">
            {results.map(r => (
              <li key={r.code}><label className="check">
                <input type="radio" name="code" checked={m.code === r.code} onChange={() => setM({ ...m, code: r.code })} />
                <code>{r.code}</code> {r.label}
              </label></li>
            ))}
          </ul>
        )}
        <label>Match
          <select value={m.predicate} onChange={e => setM({ ...m, predicate: e.target.value })}>
            {Object.entries(PREDICATES).map(([k, [label, title]]) => <option key={k} value={k}>{label}: {title.split(': ')[1]}</option>)}
          </select>
        </label>
        <label>Comment<input value={m.comment} onChange={e => setM({ ...m, comment: e.target.value })} maxLength={1000} /></label>
        <ErrorBox error={error || concepts.error} />
        <div className="row-actions">
          <button className="btn btn-primary btn-sm" disabled={!m.code || !m.conceptId}>Add for review</button>
          <button type="button" className="btn btn-ghost btn-sm" onClick={() => setOpen(false)}>Cancel</button>
        </div>
      </form>
    </div>
  )
}

/** Frozen releases of concepts and approved mappings, and the open-release files. */
export function ReleasesTab() {
  const { user } = useAuth()
  const { data, error, reload } = useApi('/dictionary/releases')
  const [form, setForm] = useState({ version: '', notes: '' })
  const [formError, setFormError] = useState(null)
  const create = async e => {
    e.preventDefault()
    setFormError(null)
    try {
      await api('/dictionary/releases', { method: 'POST', body: form })
      setForm({ version: '', notes: '' })
      reload(true)
    } catch (err) { setFormError(err) }
  }
  const setDoi = async r => {
    const doi = window.prompt('DOI of the deposited open release (e.g. 10.5281/zenodo.1234567)', r.doi || '')
    if (doi === null) return
    try { await api(`/dictionary/releases/${r.version}/doi`, { method: 'PUT', body: { doi } }); reload(true) } catch (err) { setFormError(err) }
  }
  return (
    <div className={user.admin ? 'grid-2-1' : 'stack'}>
      <Card title="Releases" subtitle="A release freezes the concepts and approved mappings. Projects choose the release their mapped and FHIR exports use.">
        <ErrorBox error={error} />
        {!data ? <Spinner /> : data.length === 0 ? <Empty title="No releases yet" /> : (
          <div className="table-scroll">
            <table className="table">
              <thead><tr><th>Version</th><th>Contents</th><th>DOI</th><th /></tr></thead>
              <tbody>
                {data.map(r => (
                  <tr key={r.version}>
                    <td><b>{r.version}</b><div className="muted small">{fmtDateTime(r.createdAt)} · {r.createdBy}</div>{r.notes && <div className="small">{r.notes}</div>}</td>
                    <td className="small">{r.concepts} concepts · {r.mappings} mappings
                      <div className="muted">mapped to: {r.openSystems.join(', ') || '–'}{r.localSystems.length > 0 && ` · local only: ${r.localSystems.join(', ')}`}</div></td>
                    <td className="small">{r.doi ? <a href={`https://doi.org/${r.doi}`} target="_blank" rel="noreferrer">{r.doi}</a> : <span className="muted">–</span>}
                      {user.admin && <div><button className="btn btn-ghost btn-sm" onClick={() => setDoi(r)}>{r.doi ? 'Change' : 'Add DOI'}</button></div>}</td>
                    <td className="num nowrap">
                      <button className="btn btn-ghost btn-sm" onClick={() => download(`/dictionary/releases/${r.version}/open-release.zip`, `medtrajectory-dictionary-${r.version}.zip`).catch(setFormError)}>Open release (.zip)</button>
                      <button className="btn btn-ghost btn-sm" onClick={() => download(`/dictionary/releases/${r.version}/fhir-package.tgz`, `medtrajectory.dictionary-${r.version}.tgz`).catch(setFormError)}>FHIR package</button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>
      {user.admin && (
        <Card title="New release" subtitle="Major: a concept removed or replaced. Minor: concepts or mappings added. Patch: label fixes.">
          <form className="form" onSubmit={create}>
            <label>Version<input value={form.version} onChange={e => setForm({ ...form, version: e.target.value })} placeholder="1.0.0" pattern="\d+\.\d+\.\d+" required /></label>
            <label>Notes<textarea rows={3} value={form.notes} onChange={e => setForm({ ...form, notes: e.target.value })} maxLength={2000} /></label>
            <ErrorBox error={formError} />
            <div className="row-actions"><button className="btn btn-primary">Create release</button></div>
          </form>
        </Card>
      )}
    </div>
  )
}
