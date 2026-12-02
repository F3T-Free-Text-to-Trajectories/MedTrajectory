import { Navigate, Route, Routes } from 'react-router-dom'
import { useAuth } from './auth'
import Layout from './components/Layout'
import Login from './pages/Login'
import Projects from './pages/Projects'
import ProjectShell from './pages/ProjectShell'
import Overview from './pages/Overview'
import DataPage from './pages/DataPage'
import Patients from './pages/Patients'
import CohortTrajectories from './pages/CohortTrajectories'
import PatientTimeline from './pages/PatientTimeline'
import Documents from './pages/Documents'
import DocumentView from './pages/DocumentView'
import ScopePage from './pages/ScopePage'
import SettingsPage from './pages/SettingsPage'
import AdminUsers from './pages/AdminUsers'
import AdminDataSources from './pages/AdminDataSources'
import Ontology from './pages/Ontology'
import Account from './pages/Account'
import { Spinner } from './components/ui'

export default function App() {
  const { user, ready } = useAuth()
  if (!ready) return <div className="center-screen"><Spinner /></div>
  if (!user) return <Login />
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route index element={<Navigate to="/projects" replace />} />
        <Route path="projects" element={<Projects />} />
        <Route path="projects/:projectId" element={<ProjectShell />}>
          <Route index element={<Overview />} />
          <Route path="data" element={<DataPage />} />
          <Route path="trajectories" element={<CohortTrajectories />} />
          <Route path="patients" element={<Patients />} />
          <Route path="patients/:patientId" element={<PatientTimeline />} />
          <Route path="documents" element={<Documents />} />
          <Route path="documents/:docId" element={<DocumentView />} />
          <Route path="scope" element={<ScopePage />} />
          <Route path="settings" element={<SettingsPage />} />
        </Route>
        <Route path="ontology" element={<Ontology />} />
        <Route path="admin/users" element={<AdminUsers />} />
        <Route path="admin/datasources" element={<AdminDataSources />} />
        <Route path="account" element={<Account />} />
        <Route path="*" element={<Navigate to="/projects" replace />} />
      </Route>
    </Routes>
  )
}
