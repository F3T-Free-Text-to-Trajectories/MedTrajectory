import { useState } from 'react'
import { useAuth } from '../auth'

export default function Login() {
  const { login } = useAuth()
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState(null)
  const [busy, setBusy] = useState(false)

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
        <p className="muted small login-foot">
          A research tool for population-level analysis of de-identified mental health records.
          It is not intended for individual clinical decision-making.
        </p>
      </div>
    </div>
  )
}
