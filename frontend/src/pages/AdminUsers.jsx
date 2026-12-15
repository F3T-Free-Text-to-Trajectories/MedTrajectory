import { useState } from 'react'
import { api } from '../api'
import { useApi } from '../hooks'
import { Badge, Card, ErrorBox, Spinner } from '../components/ui'
import { fmtDateTime } from '../format'

export default function AdminUsers() {
  const { data, error, reload } = useApi('/admin/users')
  const [form, setForm] = useState({ username: '', displayName: '', email: '', password: '', admin: false, mappingReviewer: false })
  const [formError, setFormError] = useState(null)
  const [rowError, setRowError] = useState(null)

  const create = async e => {
    e.preventDefault()
    setFormError(null)
    try {
      await api('/admin/users', { method: 'POST', body: { ...form, email: form.email || null } })
      setForm({ username: '', displayName: '', email: '', password: '', admin: false, mappingReviewer: false })
      reload(true)
    } catch (err) { setFormError(err) }
  }
  const update = async (id, body) => {
    setRowError(null)
    try { await api(`/admin/users/${id}`, { method: 'PUT', body }); reload(true) } catch (err) { setRowError(err) }
  }
  const resetPassword = id => {
    const pw = window.prompt('New password (at least 8 characters)')
    if (pw) update(id, { password: pw })
  }

  return (
    <div className="page">
      <div className="page-head"><div><h1>Users</h1><p className="muted">Create accounts, then grant access per project from each project's settings.</p></div></div>
      <div className="grid-2-1">
        <Card title="Accounts">
          <ErrorBox error={error || rowError} />
          {!data ? <Spinner /> : (
            <div className="table-scroll">
              <table className="table">
                <thead><tr><th>User</th><th>Role</th><th>Status</th><th>Last sign-in</th><th /></tr></thead>
                <tbody>
                  {data.map(u => (
                    <tr key={u.id}>
                      <td>{u.displayName}<div className="muted small">{u.username}{u.email ? ` · ${u.email}` : ''}</div></td>
                      <td><div className="badges">{u.admin ? <Badge tone="blue">Administrator</Badge> : <Badge>User</Badge>}
                        {u.mappingReviewer && <Badge tone="green" title="Approves or rejects concept-dictionary mappings">Mapping reviewer</Badge>}</div></td>
                      <td>{u.enabled ? <Badge tone="green">Active</Badge> : <Badge tone="red">Disabled</Badge>}</td>
                      <td className="small">{fmtDateTime(u.lastLoginAt)}</td>
                      <td className="num nowrap">
                        <button className="btn btn-ghost btn-sm" onClick={() => update(u.id, { admin: !u.admin })}>{u.admin ? 'Remove admin' : 'Make admin'}</button>
                        <button className="btn btn-ghost btn-sm" onClick={() => update(u.id, { mappingReviewer: !u.mappingReviewer })}>{u.mappingReviewer ? 'Remove reviewer' : 'Make reviewer'}</button>
                        <button className="btn btn-ghost btn-sm" onClick={() => update(u.id, { enabled: !u.enabled })}>{u.enabled ? 'Disable' : 'Enable'}</button>
                        <button className="btn btn-ghost btn-sm" onClick={() => resetPassword(u.id)}>Reset password</button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </Card>
        <Card title="New user">
          <form className="form" onSubmit={create}>
            <label>Username<input value={form.username} onChange={e => setForm({ ...form, username: e.target.value })} required minLength={3} /></label>
            <label>Display name<input value={form.displayName} onChange={e => setForm({ ...form, displayName: e.target.value })} /></label>
            <label>Email<input type="email" value={form.email} onChange={e => setForm({ ...form, email: e.target.value })} /></label>
            <label>Initial password<input type="password" value={form.password} onChange={e => setForm({ ...form, password: e.target.value })} required minLength={8} autoComplete="new-password" /></label>
            <label className="check"><input type="checkbox" checked={form.admin} onChange={e => setForm({ ...form, admin: e.target.checked })} />Administrator (manages users, ontology and all projects)</label>
            <label className="check"><input type="checkbox" checked={form.mappingReviewer} onChange={e => setForm({ ...form, mappingReviewer: e.target.checked })} />Mapping reviewer (a clinician-researcher who approves concept-dictionary mappings)</label>
            <ErrorBox error={formError} />
            <div className="row-actions"><button className="btn btn-primary">Create user</button></div>
          </form>
        </Card>
      </div>
    </div>
  )
}
