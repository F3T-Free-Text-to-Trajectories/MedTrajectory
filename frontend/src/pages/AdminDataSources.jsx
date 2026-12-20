import { useState } from 'react'
import { api } from '../api'
import { useApi } from '../hooks'
import { Badge, Card, ConfirmButton, Dialog, ErrorBox, Spinner } from '../components/ui'
import { fmtDateTime } from '../format'

const EXAMPLES = {
  'SQL Server': 'jdbc:sqlserver://db.example.ac.uk:1433;databaseName=research;encrypt=true;trustServerCertificate=false',
  PostgreSQL: 'jdbc:postgresql://db.example.ac.uk:5432/research',
  'MySQL / MariaDB': 'jdbc:mariadb://db.example.ac.uk:3306/research',
  Oracle: 'jdbc:oracle:thin:@//db.example.ac.uk:1521/RESEARCH'
}

const EMPTY = { id: null, name: '', description: '', jdbcUrl: '', username: '', password: '', enabled: true, projectIds: [], hasPassword: false }

export default function AdminDataSources() {
  const { data, error, reload } = useApi('/admin/datasources')
  const projects = useApi('/projects')
  const [form, setForm] = useState(null)              // null: no form open
  const [formError, setFormError] = useState(null)
  const [listError, setListError] = useState(null)
  const [tests, setTests] = useState({})
  const [saving, setSaving] = useState(false)

  const edit = d => { setFormError(null); setForm({ ...d, description: d.description || '', username: d.username || '', password: '' }) }
  const save = async e => {
    e.preventDefault()
    setFormError(null)
    setSaving(true)
    const body = {
      name: form.name, description: form.description || null, jdbcUrl: form.jdbcUrl, username: form.username || null,
      // An empty box keeps the stored password when editing.
      password: form.id && !form.password ? null : form.password,
      enabled: form.enabled, projectIds: form.projectIds
    }
    try {
      if (form.id) await api(`/admin/datasources/${form.id}`, { method: 'PUT', body })
      else await api('/admin/datasources', { method: 'POST', body })
      setForm(null)
      reload(true)
    } catch (err) { setFormError(err) } finally { setSaving(false) }
  }
  const test = async id => {
    setTests(t => ({ ...t, [id]: { running: true } }))
    try {
      const r = await api(`/admin/datasources/${id}/test`, { method: 'POST' })
      setTests(t => ({ ...t, [id]: r }))
    } catch (err) { setTests(t => ({ ...t, [id]: { ok: false, message: err.message } })) }
  }
  const remove = async id => {
    try { await api(`/admin/datasources/${id}`, { method: 'DELETE' }); if (form?.id === id) setForm(null); reload(true) } catch (err) { setListError(err) }
  }
  const toggleProject = pid => setForm(f => ({
    ...f, projectIds: f.projectIds.includes(pid) ? f.projectIds.filter(x => x !== pid) : [...f.projectIds, pid]
  }))
  const projectName = id => projects.data?.find(p => p.id === id)?.name || `#${id}`

  return (
    <div className="page">
      <div className="page-head"><div><h1>Database connections</h1>
        <p className="muted">Register research databases that analysts can import notes and medication records from with SQL.
          Each connection is only offered to the projects you select. Use a read-only database account.</p></div></div>
      <div className="row-actions"><button className="btn btn-primary" onClick={() => { setFormError(null); setForm(EMPTY) }}>Add connection</button></div>
      <div className="stack">
        <Card title="Connections">
          <ErrorBox error={error || listError} />
          {!data ? <Spinner /> : data.length === 0 ? <p className="muted">No connections yet.</p> : (
            <div className="table-scroll">
              <table className="table">
                <thead><tr><th>Connection</th><th>Projects</th><th>Status</th><th /></tr></thead>
                <tbody>
                  {data.map(d => {
                    const t = tests[d.id]
                    return (
                      <tr key={d.id} className={form?.id === d.id ? 'active' : ''}>
                        <td>
                          <b>{d.name}</b>
                          <div className="muted small mono-wrap">{d.jdbcUrl}</div>
                          <div className="muted small">{d.username ? `as ${d.username}` : 'no user'}{d.hasPassword ? ' · password stored' : ''} · updated {fmtDateTime(d.updatedAt)}</div>
                          {t && !t.running && (
                            <div className={`small ${t.ok ? 'text-good' : 'text-bad'}`}>
                              {t.ok ? `✓ ${t.product} (${t.millis} ms)` : `✕ ${t.message}`}
                            </div>
                          )}
                        </td>
                        <td className="small">{d.projectIds.length ? d.projectIds.map(projectName).join(', ') : <span className="muted">None</span>}</td>
                        <td>{d.enabled ? <Badge tone="green">Enabled</Badge> : <Badge>Disabled</Badge>}</td>
                        <td className="nowrap"><div className="row-actions">
                          <button className="btn btn-sm" onClick={() => test(d.id)} disabled={t?.running}>{t?.running ? 'Testing…' : 'Test'}</button>
                          <button className="btn btn-ghost btn-sm" onClick={() => edit(d)}>Edit</button>
                          <ConfirmButton className="btn btn-danger-ghost btn-sm" confirmText="Delete" onConfirm={() => remove(d.id)}>Delete</ConfirmButton>
                        </div></td>
                      </tr>
                    )
                  })}
                </tbody>
              </table>
            </div>
          )}
        </Card>
        {form && <Dialog title={form.id ? `Edit ${form.name}` : 'New connection'} onClose={() => setForm(null)}>
          <form className="form" onSubmit={save}>
            <label>Name<input value={form.name} onChange={e => setForm({ ...form, name: e.target.value })} required maxLength={200} placeholder="Research database" /></label>
            <label>Description <span className="muted small">shown to analysts</span>
              <input value={form.description} onChange={e => setForm({ ...form, description: e.target.value })} maxLength={1000} /></label>
            <label>JDBC URL
              <textarea rows={2} value={form.jdbcUrl} onChange={e => setForm({ ...form, jdbcUrl: e.target.value })} required className="mono" /></label>
            <div className="small muted">Examples:{' '}
              {Object.entries(EXAMPLES).map(([k, v]) => (
                <button key={k} type="button" className="link" onClick={() => setForm({ ...form, jdbcUrl: v })}>{k}</button>
              ))}
            </div>
            <label>Username<input value={form.username} onChange={e => setForm({ ...form, username: e.target.value })} autoComplete="off" /></label>
            <label>Password {form.id && form.hasPassword && <span className="muted small">leave blank to keep the stored password</span>}
              <input type="password" value={form.password} onChange={e => setForm({ ...form, password: e.target.value })} autoComplete="new-password" /></label>
            <fieldset className="checklist">
              <legend>Available to projects</legend>
              {!projects.data ? <Spinner /> : projects.data.map(p => (
                <label key={p.id} className="check"><input type="checkbox" checked={form.projectIds.includes(p.id)} onChange={() => toggleProject(p.id)} />{p.name}</label>
              ))}
            </fieldset>
            <label className="check"><input type="checkbox" checked={form.enabled} onChange={e => setForm({ ...form, enabled: e.target.checked })} />Enabled</label>
            <ErrorBox error={formError} />
            <div className="row-actions">
              <button className="btn btn-primary" disabled={saving}>{form.id ? 'Save changes' : 'Add connection'}</button>
              <button type="button" className="btn btn-ghost" onClick={() => setForm(null)}>Cancel</button>
            </div>
            <p className="muted small">Passwords are encrypted at rest and never shown again. Imports run read-only and accept a single SELECT (or WITH … SELECT) statement.</p>
          </form>
        </Dialog>}
      </div>
    </div>
  )
}
