import { useState } from 'react'
import { Link, useOutletContext } from 'react-router-dom'
import { useApi } from '../hooks'
import { Card, ErrorBox, Pager, Spinner } from '../components/ui'
import { fmtDate } from '../format'

export default function Patients() {
  const { project } = useOutletContext()
  const [q, setQ] = useState('')
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const size = 50
  const { data, error, loading } = useApi(
    `/projects/${project.id}/patients?page=${page}&size=${size}&q=${encodeURIComponent(query)}`)

  return (
    <Card title="Patients" subtitle="Pseudonymised identifiers. Open a patient to see their medication trajectory and the evidence behind it."
          actions={
            <form onSubmit={e => { e.preventDefault(); setPage(0); setQuery(q) }} className="inline-form">
              <input placeholder="Search patient ID" value={q} onChange={e => setQ(e.target.value)} aria-label="Search patient ID" />
              <button className="btn btn-ghost">Search</button>
            </form>
          }>
      <ErrorBox error={error} />
      {loading && !data ? <Spinner /> : data && (
        <>
          <table className="table">
            <thead><tr><th>Patient</th><th className="num">Notes</th><th className="num">Medication records</th><th>First record</th><th>Last record</th><th /></tr></thead>
            <tbody>
              {data.items.map(p => (
                <tr key={p.patientId}>
                  <td><Link to={`/projects/${project.id}/patients/${encodeURIComponent(p.patientId)}`}>{p.patientId}</Link></td>
                  <td className="num">{p.notes}</td>
                  <td className="num">{p.medicationRecords}</td>
                  <td>{fmtDate(p.firstDate)}</td>
                  <td>{fmtDate(p.lastDate)}</td>
                  <td className="num"><Link className="btn btn-ghost btn-sm" to={`/projects/${project.id}/patients/${encodeURIComponent(p.patientId)}`}>Timeline →</Link></td>
                </tr>
              ))}
            </tbody>
          </table>
          {data.items.length === 0 && <p className="muted">No patients match.</p>}
          <Pager page={page} size={size} total={data.total} onPage={setPage} />
        </>
      )}
    </Card>
  )
}
