import { useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api } from '../api'
import { useAuth } from '../auth'
import { useApi } from '../hooks'
import { Badge, Card, Empty, ErrorBox, Spinner } from '../components/ui'
import { fmtDate } from '../format'

export default function Projects() {
  const { user } = useAuth()
  const { data, error, loading, reload } = useApi('/projects')
  const [creating, setCreating] = useState(false)

  return (
    <div className="page">
      <div className="page-head">
        <div>
          <h1>Projects</h1>
          <p className="muted">You can only see projects you have been granted access to.</p>
        </div>
        {user.admin && <button className="btn btn-primary" onClick={() => setCreating(c => !c)}>New project</button>}
      </div>
      {creating && <CreateProject onDone={() => { setCreating(false); reload() }} />}
      <ErrorBox error={error} />
      {loading && !data ? <Spinner /> : data?.length === 0 ? (
        <Empty title="No projects yet">
          {user.admin ? 'Create a project, then upload notes and medication records.' : 'Ask an administrator to add you to a project.'}
        </Empty>
      ) : (
        <div className="project-grid">
          {data?.map(p => (
            <Link key={p.id} to={`/projects/${p.id}`} className="project-card">
              <div className="project-card-head">
                <h3>{p.name}</h3>
                <Badge tone={p.myRole === 'OWNER' ? 'blue' : p.myRole === 'ANALYST' ? 'green' : 'neutral'}>{p.myRole}</Badge>
              </div>
              <p className="muted small clamp">{p.description || 'No description'}</p>
              <div className="project-card-foot small muted">
                <span>{p.scopeSize} medications in scope</span>
                <span>Created {fmtDate(p.createdAt)}</span>
              </div>
            </Link>
          ))}
        </div>
      )}
    </div>
  )
}

function CreateProject({ onDone }) {
  const navigate = useNavigate()
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [error, setError] = useState(null)
  const submit = async e => {
    e.preventDefault()
    try {
      const p = await api('/projects', { method: 'POST', body: { name, description } })
      onDone()
      navigate(`/projects/${p.id}/scope`)
    } catch (err) { setError(err) }
  }
  return (
    <Card title="New project" subtitle="All active antipsychotics are in scope by default; you can change this next.">
      <form className="form" onSubmit={submit}>
        <label>Name<input value={name} onChange={e => setName(e.target.value)} required maxLength={200} /></label>
        <label>Description<textarea rows={3} value={description} onChange={e => setDescription(e.target.value)} maxLength={2000}
          placeholder="Research question, data source and approval reference" /></label>
        <ErrorBox error={error} />
        <div className="row-actions"><button className="btn btn-primary">Create project</button></div>
      </form>
    </Card>
  )
}
