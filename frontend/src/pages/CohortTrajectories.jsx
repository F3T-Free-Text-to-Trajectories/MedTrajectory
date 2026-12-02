import { useEffect, useMemo, useState } from 'react'
import { useNavigate, useOutletContext } from 'react-router-dom'
import { useApi } from '../hooks'
import { Card, Empty, ErrorBox, Pager, Spinner } from '../components/ui'
import { can } from './ProjectShell'
import { fmtCount, fmtDate, fmtDateTime } from '../format'
import Landscape3D, { VIEWS } from '../components/Landscape3D'
import { colorMap, Legend, LineChart, OTHER_COLOR, PatientStack, Sankey, StripChart, ViewToggle } from '../components/CohortCharts'

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
const monthLabel = ym => `${MONTHS[Number(ym.slice(5, 7)) - 1]} ${ym.slice(0, 4)}`
const pctFmt = v => `${Math.round(v)}%`
const intFmt = v => Math.round(v).toLocaleString('en-GB')
const CHART_TABLE = [{ value: 'chart', label: 'Chart' }, { value: 'table', label: 'Table' }]

export default function CohortTrajectories() {
  const { project } = useOutletContext()
  const { data, error } = useApi(`/projects/${project.id}/analytics/cohort-timelines`)
  const analyst = can(project, 'ANALYST')
  const [patientDrugs, setPatientDrugs] = useState([])

  const colorOf = useMemo(() => {
    if (!data) return () => OTHER_COLOR
    const t = data.timelines
    const level1 = t.sequences.nodes.filter(n => n.level === 1)
      .sort((a, b) => (b.patients.value ?? 0) - (a.patients.value ?? 0))
    return colorMap([
      ...t.calendar.series.map(s => s.conceptId),
      ...t.aligned.series.map(s => s.conceptId),
      ...level1.map(n => n.conceptId),
      ...patientDrugs
    ])
  }, [data, patientDrugs])

  if (error) return <ErrorBox error={error} />
  if (!data) return <Spinner />
  const t = data.timelines
  const k = t.suppressionThreshold
  if (!t.calendar.months.length) {
    return <Empty title="No medication episodes yet">Upload or import data and run extraction to see cohort trajectories.</Empty>
  }

  return (
    <div className="stack">
      <p className="muted small">
        Population views are small-number suppressed: groups of fewer than {k} patients are hidden or shown as “&lt;{k}”.
        Generated {fmtDateTime(data.generatedAt)}.
      </p>
      <LandscapeCard t={t} k={k} colorOf={colorOf} />
      <CalendarCard cal={t.calendar} k={k} colorOf={colorOf} />
      <AlignedCard al={t.aligned} k={k} colorOf={colorOf} />
      <SequencesCard seq={t.sequences} k={k} colorOf={colorOf} />
      {analyst
        ? <PatientsCard projectId={project.id} colorOf={colorOf} onDrugs={setPatientDrugs} />
        : <p className="muted small">Individual patient timelines are available to analysts and owners.</p>}
    </div>
  )
}

function LandscapeCard({ t, k, colorOf }) {
  const [basis, setBasis] = useState(t.aligned.series.length ? 'aligned' : 'calendar')
  const [measure, setMeasure] = useState('pct')
  const [view, setView] = useState(VIEWS.default)
  const [zoom, setZoom] = useState(1)
  const [mode, setMode] = useState('chart')

  const src = basis === 'aligned' ? t.aligned : t.calendar
  const x = src.months
  const denom = basis === 'aligned' ? src.atRisk : src.followUp
  const raw = src.series.map(s => ({
    key: s.conceptId, label: s.name, color: colorOf(s.conceptId), suppressedText: `<${k}`,
    values: measure === 'pct' ? s.percent : s.patients.map(c => (c.suppressed ? null : c.value))
  }))
  // Tallest ribbons at the back so they do not hide the others.
  const mean = v => { const xs = v.filter(a => a != null); return xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : 0 }
  const series = [...raw].sort((a, b) => mean(b.values) - mean(a.values))

  const label = basis === 'aligned' ? (i => (x[i] === 0 ? 'Start' : `${x[i]}m`)) : (i => x[i].slice(0, 4))
  const step = basis === 'aligned' ? 6 : (x.length > 120 ? 24 : 12)
  const ticks = x.map((_, i) => i).filter(i => (basis === 'aligned' ? x[i] % step === 0 : i % step === 0))
  const title = basis === 'aligned'
    ? (i => (x[i] === 0 ? 'Month of first antipsychotic' : `Month ${x[i]} after first antipsychotic`))
    : (i => monthLabel(x[i]))
  const fmt = measure === 'pct' ? pctFmt : intFmt

  return (
    <Card title="3D treatment landscape"
          subtitle="Each ribbon is one medication; its height is how many patients are on it over time. Drag to rotate, or use the arrow keys."
          actions={<>
            <ViewToggle value={basis} onChange={setBasis} options={[{ value: 'aligned', label: 'From first AP' }, { value: 'calendar', label: 'Calendar time' }]} />
            <ViewToggle value={measure} onChange={setMeasure} options={[{ value: 'pct', label: '%' }, { value: 'count', label: 'Patients' }]} />
            <ViewToggle value={mode} onChange={setMode} options={CHART_TABLE} />
          </>}>
      {mode === 'chart' ? (
        <>
          <div className="l3-controls">
            <span className="muted small">View</span>
            <ViewToggle value={Object.keys(VIEWS).find(v => VIEWS[v].yaw === view.yaw && VIEWS[v].pitch === view.pitch) || ''}
                        onChange={v => setView(VIEWS[v])}
                        options={[{ value: 'default', label: 'Angled' }, { value: 'front', label: 'Front' },
                          { value: 'side', label: 'Side' }, { value: 'above', label: 'Above' }]} />
            <span className="muted small">Zoom</span>
            <div className="segmented" role="group">
              <button type="button" aria-label="Zoom out" onClick={() => setZoom(z => Math.max(0.6, +(z - 0.15).toFixed(2)))}>−</button>
              <button type="button" aria-label="Zoom in" onClick={() => setZoom(z => Math.min(2, +(z + 0.15).toFixed(2)))}>+</button>
            </div>
          </div>
          <Legend items={series.map(s => ({ key: s.key, label: s.label, color: s.color }))} />
          <Landscape3D x={x} ticks={ticks} tickLabel={label} series={series} format={fmt}
                       tipTitle={title} view={view} onViewChange={setView}
                       zoom={zoom} ariaLabel="Three-dimensional view of medication use over time, one ribbon per medication"
                       extra={i => `${fmtCount(denom[i], k)} patients ${basis === 'aligned' ? 'still' : ''} in follow-up`} />
          <p className="muted small">
            {measure === 'pct'
              ? `Height: % of patients ${basis === 'aligned' ? 'still in follow-up' : 'in follow-up that month'} who are on the medication. `
              : 'Height: number of patients on the medication. '}
            Gaps are months where the count is below {k} and is suppressed. The 2D charts below show the same data.
          </p>
        </>
      ) : (
        <div className="table-scroll short">
          <table className="table table-compact">
            <thead><tr><th>{basis === 'aligned' ? 'Month' : 'Calendar month'}</th><th className="num">In follow-up</th>
              {series.map(s => <th key={s.key} className="num">{s.label}</th>)}</tr></thead>
            <tbody>
              {x.map((m, i) => (
                <tr key={m}>
                  <td>{basis === 'aligned' ? label(i) : monthLabel(m)}</td>
                  <td className="num">{fmtCount(denom[i], k)}</td>
                  {series.map(s => <td key={s.key} className="num">{s.values[i] == null ? <span className="muted">–</span> : fmt(s.values[i])}</td>)}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  )
}

function CalendarCard({ cal, k, colorOf }) {
  const [mode, setMode] = useState('count')
  const [view, setView] = useState('chart')
  const x = cal.months
  const series = cal.series.map(s => ({
    key: s.conceptId, label: s.name, color: colorOf(s.conceptId), suppressedText: `<${k}`,
    values: mode === 'count' ? s.patients.map(c => (c.suppressed ? null : c.value)) : s.percent
  }))
  const step = x.length > 120 ? 24 : x.length > 48 ? 12 : x.length > 18 ? 6 : 3
  const ticks = x.map((m, i) => i).filter(i => i % step === 0)
  const follow = cal.followUp.map(c => (c.suppressed ? null : c.value))
  return (
    <Card title="Drug use over calendar time"
          subtitle={mode === 'count' ? 'Patients with an active episode of each medication, by month'
            : 'Share of patients in follow-up with an active episode of each medication, by month'}
          actions={<>
            <ViewToggle value={mode} onChange={setMode} options={[{ value: 'count', label: 'Patients' }, { value: 'pct', label: '% in follow-up' }]} />
            <ViewToggle value={view} onChange={setView} options={CHART_TABLE} />
          </>}>
      <Legend items={series.map(s => ({ key: s.key, label: s.label, color: s.color, line: true }))} />
      {view === 'chart' ? (
        <>
          <LineChart x={x} ticks={ticks} tickLabel={i => (step >= 12 ? x[i].slice(0, 4) : monthLabel(x[i]))}
                     tipTitle={i => monthLabel(x[i])} series={series} format={mode === 'count' ? intFmt : pctFmt}
                     yMax={mode === 'pct' ? 100 : undefined} ariaLabel="Medication use by calendar month"
                     extra={i => `${fmtCount(cal.followUp[i], k)} patients in follow-up`} />
          <div className="strip-label muted small">Patients in follow-up</div>
          <StripChart x={x} values={follow} label="Patients in follow-up" format={intFmt} tipTitle={i => monthLabel(x[i])} />
        </>
      ) : (
        <div className="table-scroll short">
          <table className="table table-compact">
            <thead><tr><th>Month</th><th className="num">In follow-up</th>{cal.series.map(s => <th key={s.conceptId} className="num">{s.name}</th>)}</tr></thead>
            <tbody>
              {x.map((m, i) => (
                <tr key={m}>
                  <td>{monthLabel(m)}</td>
                  <td className="num">{fmtCount(cal.followUp[i], k)}</td>
                  {cal.series.map(s => (
                    <td key={s.conceptId} className="num">
                      {fmtCount(s.patients[i], k)}{s.percent[i] != null && <span className="muted"> ({Math.round(s.percent[i])}%)</span>}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  )
}

function AlignedCard({ al, k, colorOf }) {
  const [view, setView] = useState('chart')
  if (!al.series.length) return null
  const x = al.months
  const series = al.series.map(s => ({
    key: s.conceptId, label: s.name, color: colorOf(s.conceptId), values: s.percent, suppressedText: 'suppressed'
  }))
  const ticks = x.map((m, i) => i).filter(i => x[i] % 6 === 0)
  const label = m => (m === 0 ? 'Start' : `${m}m`)
  return (
    <Card title="Aligned from first antipsychotic"
          subtitle="Share of patients still in follow-up who are on each antipsychotic, by months since their first antipsychotic"
          actions={<ViewToggle value={view} onChange={setView} options={CHART_TABLE} />}>
      <Legend items={series.map(s => ({ key: s.key, label: s.label, color: s.color, line: true }))} />
      {view === 'chart' ? (
        <>
          <LineChart x={x} ticks={ticks} tickLabel={i => label(x[i])} series={series} format={pctFmt} yMax={100}
                     tipTitle={i => (x[i] === 0 ? 'Month of first antipsychotic' : `Month ${x[i]} after first antipsychotic`)}
                     extra={i => `${fmtCount(al.atRisk[i], k)} patients still in follow-up`}
                     ariaLabel="Antipsychotic use by months since first antipsychotic" />
          <div className="at-risk">
            <span className="muted small">In follow-up</span>
            {ticks.map(i => <span key={i} className="small"><b>{label(x[i])}</b> {fmtCount(al.atRisk[i], k)}</span>)}
          </div>
        </>
      ) : (
        <div className="table-scroll short">
          <table className="table table-compact">
            <thead><tr><th>Month</th><th className="num">In follow-up</th>{al.series.map(s => <th key={s.conceptId} className="num">{s.name}</th>)}</tr></thead>
            <tbody>
              {x.map((m, i) => (
                <tr key={m}>
                  <td>{label(m)}</td>
                  <td className="num">{fmtCount(al.atRisk[i], k)}</td>
                  {al.series.map(s => (
                    <td key={s.conceptId} className="num">
                      {s.percent[i] == null ? <span className="muted">–</span> : `${Math.round(s.percent[i])}%`}
                      <span className="muted"> ({fmtCount(s.patients[i], k)})</span>
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  )
}

function SequencesCard({ seq, k, colorOf }) {
  const [view, setView] = useState('chart')
  const names = Object.fromEntries(seq.nodes.map(n => [n.id, n]))
  const ordinal = n => ['1st', '2nd', '3rd'][n - 1] || `${n}th`
  if (!seq.nodes.length) return null
  return (
    <Card title="Treatment sequences"
          subtitle={`Order in which ${fmtCount(seq.patients, k)} patients started distinct antipsychotics (first ${seq.levels} lines). Drugs used by fewer than ${k} patients at a line are grouped as “Other”.`}
          actions={<ViewToggle value={view} onChange={setView} options={CHART_TABLE} />}>
      {view === 'chart'
        ? <Sankey sequences={seq} colorOf={colorOf} k={k} />
        : (
          <div className="table-scroll short">
            <table className="table table-compact">
              <thead><tr><th>From</th><th>To</th><th className="num">Patients</th></tr></thead>
              <tbody>
                {[...seq.links].sort((a, b) => (b.patients.value ?? 0) - (a.patients.value ?? 0)).map(l => (
                  <tr key={l.source + l.target}>
                    <td>{names[l.source]?.name} <span className="muted">({ordinal(names[l.source]?.level)})</span></td>
                    <td>{names[l.target]?.name} <span className="muted">({ordinal(names[l.target]?.level)})</span></td>
                    <td className="num">{fmtCount(l.patients, k)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      {seq.hiddenLinks > 0 && (
        <p className="muted small">{seq.hiddenLinks} transition{seq.hiddenLinks === 1 ? '' : 's'} involving fewer than {k} patients {seq.hiddenLinks === 1 ? 'is' : 'are'} not shown.</p>
      )}
    </Card>
  )
}

const FILTERS = [
  ['ALL', 'All patients'], ['TRS', 'Met treatment-resistance criteria'], ['CLOZAPINE', 'Started clozapine'],
  ['POLYPHARMACY', 'Antipsychotic polypharmacy'], ['FAILURE', 'Any treatment failure']
]
const SORTS = [
  ['FIRST_TREATMENT', 'First antipsychotic date'], ['TRIALS', 'Most antipsychotic trials'],
  ['FOLLOW_UP', 'Longest follow-up'], ['CLOZAPINE_DELAY', 'Longest delay to clozapine'], ['PATIENT', 'Patient ID']
]

function PatientsCard({ projectId, colorOf, onDrugs }) {
  const navigate = useNavigate()
  const [filter, setFilter] = useState('ALL')
  const [sort, setSort] = useState('FIRST_TREATMENT')
  const [page, setPage] = useState(0)
  const [aligned, setAligned] = useState('calendar')
  const [view, setView] = useState('chart')
  const size = 30
  const { data, error, loading } = useApi(
    `/projects/${projectId}/analytics/patient-timelines?filter=${filter}&sort=${sort}&page=${page}&size=${size}`)
  const drugKey = data ? data.drugs.map(d => d[0]).join(',') : ''
  useEffect(() => { if (data) onDrugs(data.drugs.map(d => d[0])) }, [drugKey]) // eslint-disable-line react-hooks/exhaustive-deps
  const open = id => navigate(`/projects/${projectId}/patients/${encodeURIComponent(id)}`)

  const legend = data ? [
    ...data.drugs.map(d => ({ key: d[0], label: d[1], color: colorOf(d[0]) })),
    { key: 'other', label: 'Other medications', color: OTHER_COLOR },
  ] : []

  return (
    <Card title="Individual patient timelines"
          subtitle="One row per pseudonymised patient. Viewing is audited; click a patient ID to open their full trajectory."
          actions={<>
            <ViewToggle value={aligned} onChange={setAligned} options={[{ value: 'calendar', label: 'Calendar time' }, { value: 'aligned', label: 'From first AP' }]} />
            <ViewToggle value={view} onChange={setView} options={CHART_TABLE} />
          </>}>
      <div className="filters">
        <label className="field-inline">Show
          <select value={filter} onChange={e => { setFilter(e.target.value); setPage(0) }}>
            {FILTERS.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
          </select>
        </label>
        <label className="field-inline">Sort by
          <select value={sort} onChange={e => { setSort(e.target.value); setPage(0) }}>
            {SORTS.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
          </select>
        </label>
      </div>
      <ErrorBox error={error} />
      {!data && loading && <Spinner />}
      {data && (data.total === 0 ? <Empty title="No patients match this filter" /> : (
        <>
          <div className="legend">
            <Legend items={legend} bare />
            <span className="legend-item"><span className="ev-key">▼</span>Treatment failure</span>
            <span className="legend-item"><span className="ev-key" style={{ color: '#6250d6' }}>◆</span>Resistance criteria met</span>
            <span className="legend-item"><span className="swatch swatch-line" style={{ background: '#0b0b0b' }} />Antipsychotic polypharmacy</span>
          </div>
          {view === 'chart'
            ? <PatientStack rows={data.rows} domain={data.domain} colorOf={colorOf} aligned={aligned === 'aligned'} onOpen={open} />
            : (
              <div className="table-scroll">
                <table className="table table-compact">
                  <thead><tr><th>Patient</th><th>Follow-up</th><th>First antipsychotic</th><th className="num">AP trials</th>
                    <th>Resistance criteria</th><th>Clozapine</th><th className="num">Failures</th></tr></thead>
                  <tbody>
                    {data.rows.map(r => (
                      <tr key={r.patientId} className="clickable" onClick={() => open(r.patientId)}>
                        <td><button type="button" className="link">{r.patientId}</button></td>
                        <td>{fmtDate(r.firstDate)} – {fmtDate(r.lastDate)}</td>
                        <td>{fmtDate(r.firstAntipsychoticDate)}</td>
                        <td className="num">{r.metrics.antipsychoticTrials}</td>
                        <td>{fmtDate(r.metrics.trsCriteriaDate)}</td>
                        <td>{fmtDate(r.metrics.clozapineStartDate)}</td>
                        <td className="num">{r.events.filter(e => e.type !== 'TRS_CRITERIA').length}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          <Pager page={data.page} size={data.size} total={data.total} onPage={setPage} />
        </>
      ))}
    </Card>
  )
}
