import { useEffect, useState } from 'react'
import { NavLink, Outlet } from 'react-router-dom'
import { api } from '../api'
import { useAuth } from '../auth'

export default function Layout() {
  const { user, logout } = useAuth()
  return (
    <div className="app">
      <header className="topbar">
        <NavLink to="/projects" className="brand" aria-label="MedTrajectory home">
          <svg width="26" height="26" viewBox="0 0 26 26" aria-hidden="true">
            <rect x="2" y="5" width="13" height="4" rx="2" fill="#2a78d6" />
            <rect x="9" y="11" width="15" height="4" rx="2" fill="#eb6834" />
            <rect x="5" y="17" width="10" height="4" rx="2" fill="#1baf7a" />
          </svg>
          <span>MedTrajectory</span>
        </NavLink>
        <nav className="topnav">
          <NavLink to="/projects">Projects</NavLink>
          <NavLink to="/ontology">Medication ontology</NavLink>
          {user.admin && <NavLink to="/admin/users">Users <PendingRequests /></NavLink>}
          {user.admin && <NavLink to="/admin/datasources">Databases</NavLink>}
        </nav>
        <div className="topbar-user">
          <NavLink to="/account" className="user-chip" title="Account">
            <span className="avatar">{(user.displayName || user.username).slice(0, 1).toUpperCase()}</span>
            <span className="hide-sm">{user.displayName || user.username}</span>
          </NavLink>
          <button className="btn btn-ghost btn-sm" onClick={logout}>Sign out</button>
        </div>
      </header>
      <div className="research-banner" role="note">
        Research use only: population-level analysis of de-identified data. Not for individual clinical decision-making.
      </div>
      <main className="main">
        <Outlet />
      </main>
    </div>
  )
}

/** The number of account requests waiting, beside "Users" for administrators. */
function PendingRequests() {
  const [n, setN] = useState(0)
  useEffect(() => {
    let live = true
    const load = () => api('/admin/registrations/count').then(r => live && setN(r.pending)).catch(() => {})
    load()
    const timer = setInterval(load, 120000)
    window.addEventListener('medtraj:registrations', load)
    return () => { live = false; clearInterval(timer); window.removeEventListener('medtraj:registrations', load) }
  }, [])
  if (!n) return null
  return <span className="nav-count" title={`${n} account request${n === 1 ? '' : 's'} waiting`}
               aria-label={`${n} account request${n === 1 ? '' : 's'} waiting`}>{n}</span>
}

