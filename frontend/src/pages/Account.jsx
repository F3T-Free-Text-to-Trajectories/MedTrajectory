import { useState } from 'react'
import { api } from '../api'
import { useAuth } from '../auth'
import { Card, ErrorBox } from '../components/ui'

export default function Account() {
  const { user } = useAuth()
  const [current, setCurrent] = useState('')
  const [next, setNext] = useState('')
  const [msg, setMsg] = useState(null)
  const [error, setError] = useState(null)
  const submit = async e => {
    e.preventDefault()
    setError(null)
    setMsg(null)
    try {
      await api('/auth/change-password', { method: 'POST', body: { currentPassword: current, newPassword: next } })
      setMsg('Password changed.')
      setCurrent('')
      setNext('')
    } catch (err) { setError(err) }
  }
  return (
    <div className="page narrow">
      <h1>Account</h1>
      <Card title={user.displayName || user.username} subtitle={`${user.username}${user.admin ? ' · Administrator' : ''}`}>
        <form className="form" onSubmit={submit}>
          <label>Current password<input type="password" value={current} onChange={e => setCurrent(e.target.value)} required autoComplete="current-password" /></label>
          <label>New password<input type="password" value={next} onChange={e => setNext(e.target.value)} required minLength={8} autoComplete="new-password" /></label>
          <ErrorBox error={error} />
          {msg && <div className="alert alert-info">{msg}</div>}
          <div className="row-actions"><button className="btn btn-primary">Change password</button></div>
        </form>
      </Card>
    </div>
  )
}
