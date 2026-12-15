import { useEffect, useState } from 'react'
import { Link, useNavigate, useOutletContext } from 'react-router-dom'
import { api } from '../api'
import { useAuth } from '../auth'
import { useApi } from '../hooks'
import { Badge, Card, ConfirmButton, ErrorBox, Spinner } from '../components/ui'
import { fmtDateTime } from '../format'
import { can } from './ProjectShell'
import { useDictionaryFeatures } from './Dictionary'

const FIELDS = [
  ['maxGapDays', 'Maximum gap within an episode (days)', 'Observations further apart start a new episode.'],
  ['graceDays', 'Grace period after last evidence (days)', 'Assumed exposure after the last mention of a lapsed episode.'],
  ['polypharmacyMinOverlapDays', 'Minimum overlap for polypharmacy (days)', 'Shorter overlaps are treated as cross-titration.'],
  ['psychotropicThreshold', 'Psychotropic polypharmacy threshold', 'Number of concurrent in-scope medications.'],
  ['switchWindowDays', 'Switch window (days)', 'Max gap between stopping one antipsychotic and starting another.'],
  ['minTrialsForTrs', 'Inadequate trials for treatment resistance', 'Distinct non-clozapine antipsychotics with inadequate response.'],
  ['suppressionThreshold', 'Small-number suppression threshold', 'Cohort counts from 1 to this value minus 1 are hidden. 0 disables.']
]

export default function SettingsPage() {
  const { project, reloadProject } = useOutletContext()
  const owner = can(project, 'OWNER')
  const features = useDictionaryFeatures()
  return (
    <div className="stack">
      <div className="grid-2">
        <AnalyticSettings project={project} editable={owner} onSaved={reloadProject} />
        <div className="stack">
          <ExtractionSettings project={project} editable={owner} onSaved={reloadProject} />
          {features.mappingsEnabled && <DictionaryRelease project={project} editable={owner} onSaved={reloadProject} />}
        </div>
      </div>
      <Members project={project} editable={owner} />
      {owner && <ProjectDetails project={project} onSaved={reloadProject} />}
      {owner && <Audit project={project} />}
    </div>
  )
}

function AnalyticSettings({ project, editable, onSaved }) {
  const [values, setValues] = useState(project.settings)
  const [msg, setMsg] = useState(null)
  const [error, setError] = useState(null)
  useEffect(() => setValues(project.settings), [project.settings])
  const save = async e => {
    e.preventDefault()
    setError(null)
    try {
      await api(`/projects/${project.id}/settings`, { method: 'PUT', body: values })
      setMsg('Saved. Analytics will be recalculated with these assumptions.')
      onSaved()
    } catch (err) { setError(err) }
  }
  return (
    <Card title="Analytic assumptions" subtitle="Transparent parameters used to derive episodes and patterns">
      <form className="form" onSubmit={save}>
        {FIELDS.map(([key, label, help]) => (
          <label key={key}>{label}
            <input type="number" value={values[key]} disabled={!editable}
                   onChange={e => setValues({ ...values, [key]: Number(e.target.value) })} />
            <span className="muted small">{help}</span>
          </label>
        ))}
        <ErrorBox error={error} />
        {msg && <div className="alert alert-info">{msg}</div>}
        {editable && <div className="row-actions"><button className="btn btn-primary">Save assumptions</button></div>}
      </form>
    </Card>
  )
}

const MODE_LABELS = {
  RULES: 'Rules',
  LLM: 'LLM only',
  HYBRID: 'Hybrid',
  MEDSPACY: 'medSpaCy'
}
const BASE_LABELS = { RULES: 'Rules', MEDSPACY: 'medSpaCy' }
const MODE_HELP = {
  RULES: 'Transparent rule-based extraction. No model needed.',
  LLM: 'The model reads each note that names an in-scope drug; a drug it does not report is not recorded. The rules are used only if a call fails.',
  HYBRID: 'The hybrid base (rules or medSpaCy) and the model both read each note. The model\'s reading of certainty, action, response, adherence and side effects is laid over the base, and drugs only the model finds are added.',
  MEDSPACY: 'medSpaCy (ConText and sections) decides each mention\'s certainty and finds side effects and response; the rules add dose, action and adherence. No model needed; needs the medSpaCy service.'
}

function ExtractionSettings({ project, editable, onSaved }) {
  const options = useApi('/extraction/options')
  const fromProject = p => ({ mode: (p.extraction || {}).mode || '', hybridBase: (p.extraction || {}).hybridBase || '' })
  const [values, setValues] = useState(fromProject(project))
  const [msg, setMsg] = useState(null)
  const [error, setError] = useState(null)
  useEffect(() => setValues(fromProject(project)), [project.extraction])
  const o = options.data
  const effectiveMode = values.mode || (o && o.defaultMode)
  const usesModel = effectiveMode === 'LLM' || effectiveMode === 'HYBRID'
  const save = async e => {
    e.preventDefault()
    setError(null); setMsg(null)
    try {
      await api(`/projects/${project.id}/extraction`, { method: 'PUT', body: values })
      setMsg('saved')
      onSaved()
    } catch (err) { setError(err) }
  }
  return (
    <Card title="Extraction" subtitle="How this project's notes are read. Blank choices use the deployment's defaults.">
      <ErrorBox error={options.error} />
      {!o ? <Spinner /> : (
        <form className="form" onSubmit={save}>
          <label>Extraction type
            <select value={values.mode} disabled={!editable} onChange={e => setValues({ ...values, mode: e.target.value })}>
              <option value="">Deployment default ({MODE_LABELS[o.defaultMode] || o.defaultMode})</option>
              {o.modes.map(m => <option key={m} value={m}>{MODE_LABELS[m] || m}</option>)}
            </select>
            <span className="muted small">{MODE_HELP[effectiveMode]}</span>
          </label>
          {effectiveMode === 'HYBRID' && (
            <label>Hybrid base
              <select value={values.hybridBase} disabled={!editable} onChange={e => setValues({ ...values, hybridBase: e.target.value })}>
                <option value="">Deployment default ({BASE_LABELS[o.defaultHybridBase] || o.defaultHybridBase})</option>
                {o.hybridBases.map(b => <option key={b} value={b}>{BASE_LABELS[b] || b}</option>)}
              </select>
              <span className="muted small">What the model's reading is combined with: Rules or medSpaCy. medSpaCy needs the medSpaCy service running.</span>
            </label>
          )}
          {usesModel && (
            <p className="muted small">
              Model: {o.model || 'as configured for the deployment'}. The model and its server are set for the whole
              deployment (LLM_* settings), and are the same for every project.
            </p>
          )}
          <ErrorBox error={error} />
          {msg && (
            <div className="alert alert-info">
              Saved. Newly imported notes use this extraction type. To apply it to notes already processed, re-run
              extraction on <Link to={`/projects/${project.id}/data`}>Data &amp; pipeline</Link>.
            </div>
          )}
          {editable && <div className="row-actions"><button className="btn btn-primary">Save extraction type</button></div>}
        </form>
      )}
    </Card>
  )
}

function Members({ project, editable }) {
  const members = useApi(`/projects/${project.id}/members`)
  const users = useApi(editable ? '/users' : null)
  const [userId, setUserId] = useState('')
  const [role, setRole] = useState('ANALYST')
  const [error, setError] = useState(null)
  const set = async (uid, r) => {
    setError(null)
    try { await api(`/projects/${project.id}/members`, { method: 'PUT', body: { userId: Number(uid), role: r } }); members.reload(true) }
    catch (e) { setError(e) }
  }
  const remove = async uid => {
    setError(null)
    try { await api(`/projects/${project.id}/members/${uid}`, { method: 'DELETE' }); members.reload(true) }
    catch (e) { setError(e) }
  }
  const memberIds = new Set((members.data || []).map(m => m.userId))
  return (
    <Card title="Members" subtitle="Viewers see suppressed cohort summaries only; analysts can also view patient timelines, documents, upload and export; owners manage scope, settings and members.">
      <ErrorBox error={error || members.error} />
      {!members.data ? <Spinner /> : (
        <table className="table compact">
          <thead><tr><th>User</th><th>Role</th><th /></tr></thead>
          <tbody>
            {members.data.map(m => (
              <tr key={m.userId}>
                <td>{m.displayName || m.username}<div className="muted small">{m.username}</div></td>
                <td>
                  {editable ? (
                    <select value={m.role} onChange={e => set(m.userId, e.target.value)} aria-label={`Role for ${m.username}`}>
                      <option>VIEWER</option><option>ANALYST</option><option>OWNER</option>
                    </select>
                  ) : <Badge>{m.role}</Badge>}
                </td>
                <td className="num">{editable && <ConfirmButton className="btn btn-ghost btn-sm" confirmText="Remove" onConfirm={() => remove(m.userId)}>Remove</ConfirmButton>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {editable && users.data && (
        <form className="inline-form" onSubmit={e => { e.preventDefault(); if (userId) { set(userId, role); setUserId('') } }}>
          <select value={userId} onChange={e => setUserId(e.target.value)} aria-label="User to add">
            <option value="">Add a user…</option>
            {users.data.filter(u => !memberIds.has(u.id)).map(u => <option key={u.id} value={u.id}>{u.displayName} ({u.username})</option>)}
          </select>
          <select value={role} onChange={e => setRole(e.target.value)} aria-label="Role">
            <option>VIEWER</option><option>ANALYST</option><option>OWNER</option>
          </select>
          <button className="btn btn-primary" disabled={!userId}>Add</button>
        </form>
      )}
    </Card>
  )
}

function ProjectDetails({ project, onSaved }) {
  const { user } = useAuth()
  const navigate = useNavigate()
  const [name, setName] = useState(project.name)
  const [description, setDescription] = useState(project.description || '')
  const [error, setError] = useState(null)
  const save = async e => {
    e.preventDefault()
    try { await api(`/projects/${project.id}`, { method: 'PUT', body: { name, description } }); onSaved() } catch (err) { setError(err) }
  }
  const del = async () => {
    try { await api(`/projects/${project.id}`, { method: 'DELETE' }); navigate('/projects') } catch (err) { setError(err) }
  }
  return (
    <Card title="Project details">
      <form className="form" onSubmit={save}>
        <label>Name<input value={name} onChange={e => setName(e.target.value)} required /></label>
        <label>Description<textarea rows={3} value={description} onChange={e => setDescription(e.target.value)} /></label>
        <ErrorBox error={error} />
        <div className="row-actions">
          <button className="btn btn-primary">Save</button>
          {user.admin && <ConfirmButton className="btn btn-danger-ghost" confirmText="Delete project and all its data" onConfirm={del}>Delete project…</ConfirmButton>}
        </div>
      </form>
    </Card>
  )
}

function Audit({ project }) {
  const { data } = useApi(`/projects/${project.id}/audit`)
  return (
    <Card title="Audit log" subtitle="Uploads, patient-level views, exports and configuration changes">
      {!data ? <Spinner /> : (
        <div className="table-scroll short">
          <table className="table compact">
            <thead><tr><th>When</th><th>User</th><th>Action</th><th>Detail</th></tr></thead>
            <tbody>
              {data.map(a => (
                <tr key={a.id}><td className="nowrap">{fmtDateTime(a.timestamp)}</td><td>{a.username}</td>
                  <td><code>{a.action}</code></td><td className="small">{a.detail}</td></tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  )
}

/** The concept-dictionary release this project's mapped and FHIR exports use. */
function DictionaryRelease({ project, editable, onSaved }) {
  const releases = useApi('/dictionary/releases')
  const [version, setVersion] = useState(project.dictionaryVersion || '')
  const [msg, setMsg] = useState(null)
  const [error, setError] = useState(null)
  useEffect(() => setVersion(project.dictionaryVersion || ''), [project.dictionaryVersion])
  const save = async e => {
    e.preventDefault()
    setError(null)
    try {
      await api(`/projects/${project.id}/dictionary-release`, { method: 'PUT', body: { version: version || null } })
      setMsg(version ? `Mapped exports now use dictionary release ${version}.` : 'No dictionary release: exports carry MedTrajectory codes only.')
      onSaved()
    } catch (err) { setError(err) }
  }
  return (
    <Card title="Concept dictionary" subtitle="The dictionary release used by mapped and FHIR exports. Move to a newer release deliberately: exports record which one they used.">
      <ErrorBox error={releases.error || error} />
      {!releases.data ? <Spinner /> : (
        <form className="form" onSubmit={save}>
          <label>Dictionary release
            <select value={version} disabled={!editable} onChange={e => setVersion(e.target.value)}>
              <option value="">None (MedTrajectory codes only)</option>
              {releases.data.map(r => <option key={r.version} value={r.version}>{r.version} · {r.mappings} mappings{r.doi ? ` · ${r.doi}` : ''}</option>)}
            </select>
          </label>
          {editable && <div className="row-actions"><button className="btn btn-primary">Save dictionary release</button>{msg && <span className="muted small">{msg}</span>}</div>}
        </form>
      )}
    </Card>
  )
}
