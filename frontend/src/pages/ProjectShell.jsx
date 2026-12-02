import { NavLink, Outlet, useParams } from 'react-router-dom'
import { useApi } from '../hooks'
import { Badge, ErrorBox, Spinner } from '../components/ui'

const rank = { VIEWER: 1, ANALYST: 2, OWNER: 3 }
export const can = (project, role) => project && rank[project.myRole] >= rank[role]

export default function ProjectShell() {
  const { projectId } = useParams()
  const { data: project, error, reload } = useApi(`/projects/${projectId}`)
  if (error) return <div className="page"><ErrorBox error={error} /></div>
  if (!project) return <div className="page"><Spinner /></div>
  const base = `/projects/${projectId}`
  return (
    <div className="page">
      <div className="page-head">
        <div>
          <div className="crumbs"><NavLink to="/projects">Projects</NavLink> /</div>
          <h1>{project.name} <Badge tone="blue">{project.myRole}</Badge></h1>
          {project.description && <p className="muted">{project.description}</p>}
        </div>
      </div>
      <nav className="tabs" aria-label="Project sections">
        <NavLink end to={base}>Cohort overview</NavLink>
        <NavLink to={`${base}/trajectories`}>Cohort trajectories</NavLink>
        {can(project, 'ANALYST') && <NavLink to={`${base}/patients`}>Patient trajectories</NavLink>}
        {can(project, 'ANALYST') && <NavLink to={`${base}/documents`}>Documents</NavLink>}
        {can(project, 'ANALYST') && <NavLink to={`${base}/data`}>Data &amp; pipeline</NavLink>}
        <NavLink to={`${base}/scope`}>Medication scope</NavLink>
        <NavLink to={`${base}/settings`}>Settings &amp; members</NavLink>
      </nav>
      <Outlet context={{ project, reloadProject: reload }} />
    </div>
  )
}
