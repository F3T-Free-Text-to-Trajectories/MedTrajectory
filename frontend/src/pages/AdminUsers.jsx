import { useState } from 'react'
import { api } from '../api'
import { useApi } from '../hooks'
import { Badge, Card, ConfirmButton, Dialog, ErrorBox, Spinner } from '../components/ui'
import { fmtDateTime } from '../format'

export default function AdminUsers() {
  const { data, error, reload } = useApi('/admin/users')
  const [form, setForm] = useState({ username: '', displayName: '', email: '', password: '', admin: false, mappingReviewer: false })
  const [formError, setFormError] = useState(null)
  const [rowError, setRowError] = useState(null)
  const [editing, setEditing] = useState(null)              // the user whose details are being corrected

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
      <AccountRequests onApproved={() => reload(true)} />
      {editing && <EditUser user={editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); reload(true) }} />}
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
                        <button className="btn btn-ghost btn-sm" onClick={() => setEditing(u)}>Edit</button>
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

/** Requests sent from the sign-in page: approve (creating the user) or decline. Shown while any are pending. */
function AccountRequests({ onApproved }) {
  const { data, error, reload } = useApi('/admin/registrations')
  const [showDecided, setShowDecided] = useState(false)
  const pending = data?.pending || []
  const decided = data?.decided || []
  const changed = () => { reload(true); window.dispatchEvent(new Event('medtraj:registrations')) }
  if (!data && !error) return null
  if (pending.length === 0 && !showDecided) {
    return decided.length > 0
      ? <p className="muted small">No account requests waiting. <button className="link" onClick={() => setShowDecided(true)}>Show recent decisions</button></p>
      : null
  }
  return (
    <Card title={`Account requests${pending.length ? ` (${pending.length} waiting)` : ''}`}
          subtitle="Approving creates the account with the password the requester chose; add them to projects from each project's settings."
          actions={decided.length > 0 && <button className="btn btn-ghost btn-sm" onClick={() => setShowDecided(!showDecided)}>
            {showDecided ? 'Hide recent decisions' : 'Show recent decisions'}</button>}>
      <ErrorBox error={error} />
      {pending.length === 0 ? <p className="muted">No requests waiting.</p> : (
        <div className="table-scroll">
          <table className="table">
            <thead><tr><th>Requested account</th><th>Note to the administrator</th><th>Sent</th><th /></tr></thead>
            <tbody>{pending.map(r => <RequestRow key={r.id} r={r} onDone={() => { changed(); onApproved() }} />)}</tbody>
          </table>
        </div>
      )}
      {showDecided && (
        <div className="table-scroll">
          <h3 className="small muted">Recent decisions</h3>
          <table className="table">
            <thead><tr><th>Account</th><th>Decision</th><th>By</th><th>When</th></tr></thead>
            <tbody>{decided.map(r => (
              <tr key={r.id}>
                <td><b>{r.username}</b><div className="muted small">{r.email}</div></td>
                <td>{r.status === 'APPROVED' ? <Badge tone="green">Approved</Badge> : <Badge tone="red">Declined</Badge>}
                  {r.reason && <div className="small">{r.reason}</div>}</td>
                <td className="small">{r.decidedBy}</td>
                <td className="small">{fmtDateTime(r.decidedAt)}</td>
              </tr>
            ))}</tbody>
          </table>
        </div>
      )}
    </Card>
  )
}

function RequestRow({ r, onDone }) {
  const [roles, setRoles] = useState({ admin: false, mappingReviewer: false })
  const [declining, setDeclining] = useState(false)
  const [reason, setReason] = useState('')
  const [error, setError] = useState(null)
  const act = async (path, body) => {
    setError(null)
    try { await api(`/admin/registrations/${r.id}/${path}`, { method: 'POST', body }); onDone() } catch (err) { setError(err) }
  }
  return (
    <tr>
      <td><b>{r.displayName || r.username}</b><div className="muted small">{r.username} · {r.email}</div></td>
      <td className="small pre-wrap">{r.note || <span className="muted">No note</span>}</td>
      <td className="small nowrap">{fmtDateTime(r.createdAt)}</td>
      <td>
        {declining ? (
          <form className="inline-form" onSubmit={e => { e.preventDefault(); act('reject', { reason: reason || null }) }}>
            <input value={reason} onChange={e => setReason(e.target.value)} maxLength={500} placeholder="Reason (optional, shown to them)"
                   aria-label={`Reason for declining ${r.username}`} />
            <button className="btn btn-danger btn-sm">Decline</button>
            <button type="button" className="btn btn-ghost btn-sm" onClick={() => setDeclining(false)}>Cancel</button>
          </form>
        ) : (
          <div className="stack-sm">
            <label className="check small"><input type="checkbox" checked={roles.admin} onChange={e => setRoles({ ...roles, admin: e.target.checked })} />Administrator</label>
            <label className="check small"><input type="checkbox" checked={roles.mappingReviewer}
                                                  onChange={e => setRoles({ ...roles, mappingReviewer: e.target.checked })} />Mapping reviewer</label>
            <div className="row-actions">
              <ConfirmButton className="btn btn-primary btn-sm" confirmText={roles.admin ? 'Approve as administrator' : 'Approve'}
                             onConfirm={() => act('approve', roles)}>Approve</ConfirmButton>
              <button className="btn btn-ghost btn-sm" onClick={() => setDeclining(true)}>Decline…</button>
            </div>
          </div>
        )}
        <ErrorBox error={error} />
      </td>
    </tr>
  )
}

/** An administrator corrects a user's display name or email. The username cannot change. */
function EditUser({ user, onClose, onSaved }) {
  const [displayName, setDisplayName] = useState(user.displayName || '')
  const [email, setEmail] = useState(user.email || '')
  const [error, setError] = useState(null)
  const [busy, setBusy] = useState(false)
  const save = async e => {
    e.preventDefault()
    setError(null)
    setBusy(true)
    try {
      await api(`/admin/users/${user.id}`, { method: 'PUT', body: { displayName, email } })
      onSaved()
    } catch (err) { setError(err) } finally { setBusy(false) }
  }
  return (
    <Dialog title={`Edit ${user.username}`} onClose={onClose}>
      <form className="form" onSubmit={save}>
        <label>Display name<input value={displayName} onChange={e => setDisplayName(e.target.value)} maxLength={200}
                                  placeholder={user.username} /></label>
        <label>Email<input type="email" value={email} onChange={e => setEmail(e.target.value)} maxLength={200} /></label>
        <p className="muted small">The username ({user.username}) cannot change. A blank display name shows the username; a blank
          email removes it. Each email can belong to one account only.</p>
        <ErrorBox error={error} />
        <div className="row-actions">
          <button className="btn btn-primary" disabled={busy}>{busy ? 'Saving…' : 'Save changes'}</button>
          <button type="button" className="btn btn-ghost" onClick={onClose}>Cancel</button>
        </div>
      </form>
    </Dialog>
  )
}

