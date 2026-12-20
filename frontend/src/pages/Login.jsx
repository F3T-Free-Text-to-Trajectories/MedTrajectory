import { useEffect, useState } from 'react'
import { api } from '../api'
import { useAuth } from '../auth'

export default function Login() {
  const { login } = useAuth()
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState(null)
  const [busy, setBusy] = useState(false)
  const [requesting, setRequesting] = useState(false)
  const [registration, setRegistration] = useState(false)
  useEffect(() => {
    api('/auth/registration').then(r => setRegistration(!!r?.enabled)).catch(() => setRegistration(false))
  }, [])

  const submit = async e => {
    e.preventDefault()
    setBusy(true)
    setError(null)
    try { await login(username, password) } catch (err) { setError(err.message) } finally { setBusy(false) }
  }

  return (
    <div className="login-wrap">
      <div className="login-card">
        <div className="login-brand">
          <svg width="40" height="40" viewBox="0 0 26 26" aria-hidden="true">
            <rect x="2" y="5" width="13" height="4" rx="2" fill="#2a78d6" />
            <rect x="9" y="11" width="15" height="4" rx="2" fill="#eb6834" />
            <rect x="5" y="17" width="10" height="4" rx="2" fill="#1baf7a" />
          </svg>
          <div>
            <h1>MedTrajectory</h1>
            <p className="muted">From free text to trajectories: medication patterns in psychosis care</p>
          </div>
        </div>
        {requesting ? <RequestAccount onBack={() => setRequesting(false)} /> : <>
        <form onSubmit={submit} className="form">
          <label>Username
            <input autoFocus autoComplete="username" value={username} onChange={e => setUsername(e.target.value)} required />
          </label>
          <label>Password
            <input type="password" autoComplete="current-password" value={password} onChange={e => setPassword(e.target.value)} required />
          </label>
          {error && <div className="alert alert-error" role="alert">{error}</div>}
          <button className="btn btn-primary btn-block" disabled={busy}>{busy ? 'Signing in…' : 'Sign in'}</button>
        </form>
        {registration && <p className="small login-switch">No account? <button type="button" className="link"
          onClick={() => { setError(null); setRequesting(true) }}>Request an account</button></p>}
        </>}
        <p className="muted small login-foot">
          A research tool for population-level analysis of de-identified mental health records.
          It is not intended for individual clinical decision-making.
        </p>
      </div>
    </div>
  )
}

/** Asks for an account; an administrator approves it, then the requester signs in with the password chosen here. */
function RequestAccount({ onBack }) {
  const [f, setF] = useState({ username: '', displayName: '', email: '', password: '', confirm: '', note: '' })
  const [error, setError] = useState(null)
  const [busy, setBusy] = useState(false)
  const [sent, setSent] = useState(null)
  const set = k => e => setF({ ...f, [k]: e.target.value })

  const submit = async e => {
    e.preventDefault()
    setError(null)
    if (f.password !== f.confirm) { setError('The two passwords do not match'); return }
    setBusy(true)
    try {
      const r = await api('/auth/register', { method: 'POST', body: {
        username: f.username, displayName: f.displayName || null, email: f.email, password: f.password, note: f.note || null } })
      setSent(r.message)
    } catch (err) { setError(err.message) } finally { setBusy(false) }
  }

  if (sent) return (
    <div className="stack">
      <div className="alert alert-info" role="status">{sent}</div>
      <button className="btn btn-block" onClick={onBack}>Back to sign in</button>
    </div>
  )
  return (
    <form onSubmit={submit} className="form">
      <h2 className="login-subhead">Request an account</h2>
      <p className="muted small">An administrator reviews each request. You can sign in once it is approved.</p>
      <label>Username
        <input autoFocus autoComplete="username" value={f.username} onChange={set('username')} required minLength={3} maxLength={100}
               pattern="[A-Za-z0-9._@-]+" title="Letters, digits and . _ @ - only" /></label>
      <label>Full name<input autoComplete="name" value={f.displayName} onChange={set('displayName')} maxLength={200} /></label>
      <label>Email<input type="email" autoComplete="email" value={f.email} onChange={set('email')} required maxLength={200} /></label>
      <label>Password <span className="muted small">at least 8 characters</span>
        <input type="password" autoComplete="new-password" value={f.password} onChange={set('password')} required minLength={8} maxLength={200} /></label>
      <label>Confirm password
        <input type="password" autoComplete="new-password" value={f.confirm} onChange={set('confirm')} required minLength={8} maxLength={200} /></label>
      <label>Note to the administrator <span className="muted small">optional</span>
        <textarea rows={3} value={f.note} onChange={set('note')} maxLength={1000}
                  placeholder="Who you are and what you need access to, e.g. F3T team, clozapine project" /></label>
      {error && <div className="alert alert-error" role="alert">{error}</div>}
      <button className="btn btn-primary btn-block" disabled={busy}>{busy ? 'Sending…' : 'Send request'}</button>
      <button type="button" className="btn btn-ghost btn-block" onClick={onBack}>Back to sign in</button>
    </form>
  )
}
