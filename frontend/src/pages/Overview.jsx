import { Link, useOutletContext } from 'react-router-dom'
import { useApi } from '../hooks'
import { BarList, Card, Empty, ErrorBox, Spinner, Stat, Swatch } from '../components/ui'
import { CLASS_COLORS, PATTERN, RESPONSE, classColor, classLabel, countValue, fmtCount, fmtDateTime, fmtDays } from '../format'
import { can } from './ProjectShell'

export default function Overview() {
  const { project } = useOutletContext()
  const base = `/projects/${project.id}`
  const stats = useApi(`${base}/stats`)
  const cohort = useApi(`${base}/analytics/cohort`)

  if (cohort.error) return <ErrorBox error={cohort.error} />
  if (!cohort.data) return <Spinner label="Building cohort trajectories…" />
  const s = cohort.data.summary
  const k = s.suppressionThreshold
  const c = x => fmtCount(x, k)
  const st = stats.data

  if (countValue(s.patients) === 0) {
    return (
      <Empty title="No data in this project yet">
        {can(project, 'ANALYST') ? <>Upload clinical notes and medication records on the <Link to={`${base}/data`}>Data &amp; pipeline</Link> tab.</> : 'An analyst has not uploaded data yet.'}
      </Empty>
    )
  }

  const drugRows = s.drugs.map(d => ({ key: d.conceptId, label: d.name, count: d.patients, color: classColor(d.drugClass) }))
  const classesPresent = Object.keys(CLASS_COLORS).filter(cl => s.drugs.some(d => d.drugClass === cl))
  const patternRows = s.treatmentPatterns.map(r => ({ key: r.key, label: PATTERN[r.key]?.label || r.label, count: r.patients, color: PATTERN[r.key]?.color }))
  const firstLine = s.firstLineAntipsychotic.map(r => ({ key: r.key, label: r.label, count: r.patients, color: CLASS_COLORS.ANTIPSYCHOTIC }))
  const trials = s.antipsychoticTrialDistribution.map(r => ({ key: r.key, label: r.label, count: r.patients }))
  const sideEffects = s.sideEffects.map(r => ({ key: r.key, label: r.label, count: r.patients, color: '#6250d6' }))
  const combos = s.polypharmacy.commonAntipsychoticCombinations.map(r => ({ key: r.key, label: r.label, count: r.patients, color: CLASS_COLORS.ANTIPSYCHOTIC }))
  const tr = s.treatmentResistance

  return (
    <div className="stack">
      <div className="stats-row">
        <Stat label="Patients" value={c(s.patients)} hint={st ? `${st.notes.toLocaleString('en-GB')} notes · ${st.medicationRecords.toLocaleString('en-GB')} records` : null} />
        <Stat label="With in-scope medication" value={c(s.patientsWithExposure)} hint={st ? `${st.mentions.toLocaleString('en-GB')} mentions extracted` : null} />
        <Stat label="Antipsychotic polypharmacy" value={c(s.polypharmacy.antipsychoticPatients)}
              hint={s.polypharmacy.medianAntipsychoticDays != null ? `median ${fmtDays(s.polypharmacy.medianAntipsychoticDays)}` : '≥2 antipsychotics concurrently'} />
        <Stat label="Any treatment failure" value={c(s.patientsWithTreatmentFailure)} hint="switch or stop for inefficacy or intolerance" />
        <Stat label="Met treatment-resistance criteria" value={c(tr.meetingCriteria)} hint={`${c(tr.meetingCriteriaWithoutClozapine)} not (yet) started on clozapine`} />
        <Stat label="Started clozapine" value={c(tr.startedClozapine)}
              hint={tr.medianClozapineDelayDays != null ? `median delay ${fmtDays(tr.medianClozapineDelayDays)} after criteria met` : null} />
      </div>

      <div className="grid-2">
        <Card title="Medication exposure" subtitle="Patients with at least one exposure episode, by medication">
          <div className="legend">
            {classesPresent.map(cl => <span key={cl}><Swatch color={classColor(cl)} />{classLabel(cl)}</span>)}
          </div>
          <BarList rows={drugRows} k={k} />
        </Card>
        <Card title="Documented treatment response" subtitle="Patients with each response category documented in notes, per medication">
          <ResponseStack drugs={s.drugs.filter(d => Object.values(d.responses).some(x => x.value))} k={k} />
        </Card>
      </div>

      <div className="grid-2">
        <Card title="Treatment patterns" subtitle="Patients with at least one event of each type (antipsychotics)">
          <BarList rows={patternRows} k={k} color="#52514e" />
        </Card>
        <Card title="Antipsychotic switches" subtitle="Most common sequences between consecutive antipsychotics">
          {s.switches.length === 0 ? <p className="muted small">No switches detected.</p> : (
            <table className="table compact">
              <thead><tr><th>From</th><th></th><th>To</th><th className="num">Patients</th></tr></thead>
              <tbody>
                {s.switches.slice(0, 10).map(t => (
                  <tr key={t.fromConceptId + t.toConceptId}>
                    <td>{t.fromName}</td><td className="muted">→</td><td>{t.toName}</td>
                    <td className="num">{c(t.patients)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </Card>
      </div>

      <div className="grid-3">
        <Card title="First-line antipsychotic">
          <BarList rows={firstLine} k={k} />
        </Card>
        <Card title="Antipsychotic trials per patient">
          <BarList rows={trials} k={k} color="#256abf" />
        </Card>
        <Card title="Antipsychotic combinations" subtitle="Sustained concurrent use (polypharmacy periods)">
          <BarList rows={combos} k={k} />
        </Card>
      </div>

      <div className="grid-2">
        <Card title="Side effects documented" subtitle="Patients with each side effect attributed to an in-scope medication">
          <BarList rows={sideEffects} k={k} />
        </Card>
        <Card title="Discontinuation reasons by medication" subtitle="Patients whose episode ended for adverse effects or inadequate response">
          <table className="table compact">
            <thead><tr><th>Medication</th><th className="num">Episodes</th><th className="num">Median length</th><th className="num">Stopped: adverse effects</th><th className="num">Stopped: inefficacy</th></tr></thead>
            <tbody>
              {s.drugs.slice(0, 15).map(d => (
                <tr key={d.conceptId}>
                  <td><Swatch color={classColor(d.drugClass)} />{d.name}</td>
                  <td className="num">{c(d.episodes)}</td>
                  <td className="num">{fmtDays(d.medianEpisodeDays)}</td>
                  <td className="num">{c(d.discontinuedForAdverseEffects)}</td>
                  <td className="num">{c(d.discontinuedForInefficacy)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </Card>
      </div>

      <Card title="Assumptions behind these results" subtitle={`Generated ${fmtDateTime(cohort.data.generatedAt)}`}
            actions={can(project, 'OWNER') && <Link className="btn btn-ghost btn-sm" to={`/projects/${project.id}/settings`}>Edit settings</Link>}>
        <ul className="assumptions small">
          <li>Observations of the same medication up to <b>{s.config.maxGapDays} days</b> apart form one episode; lapsed episodes extend <b>{s.config.graceDays} days</b> past the last evidence.</li>
          <li>Concurrent use counts as polypharmacy only after <b>{s.config.polypharmacyMinOverlapDays} days</b> of overlap (shorter overlaps are treated as cross-titration); psychotropic polypharmacy means <b>≥{s.config.psychotropicThreshold}</b> in-scope medications.</li>
          <li>A switch is a new antipsychotic started within <b>{s.config.switchWindowDays} days</b> of stopping another. Treatment-resistance criteria: inadequate response documented for <b>{s.config.minTrialsForTrs}</b> different non-clozapine antipsychotics.</li>
          <li>Counts between 1 and {k - 1} are suppressed (shown as &lt;{k}) to reduce re-identification risk. Historical, hypothetical and negated mentions do not create exposure.</li>
        </ul>
      </Card>
    </div>
  )
}

const RESPONSE_ORDER = ['GOOD', 'PARTIAL', 'NONE', 'WORSENING']

/** Stacked horizontal bars of response categories per medication (counts are patients). */
function ResponseStack({ drugs, k }) {
  if (!drugs.length) return <p className="muted small">No treatment response documented yet.</p>
  const totals = drugs.map(d => RESPONSE_ORDER.reduce((a, r) => a + (d.responses[r]?.value || 0), 0))
  const max = Math.max(1, ...totals)
  return (
    <div>
      <div className="legend">
        {RESPONSE_ORDER.map(r => <span key={r}><Swatch color={RESPONSE[r].color} />{RESPONSE[r].label}</span>)}
      </div>
      <ul className="barlist">
        {drugs.map((d, i) => {
          const hasSuppressed = RESPONSE_ORDER.some(r => d.responses[r]?.suppressed)
          const tip = RESPONSE_ORDER.map(r => `${RESPONSE[r].short}: ${fmtCount(d.responses[r], k)}`).join(' · ')
          return (
            <li key={d.conceptId} title={`${d.name} — ${tip}`}>
              <span className="barlist-label">{d.name}</span>
              <span className="barlist-track">
                <span className="stack-inner" style={{ width: `${(100 * totals[i]) / max}%` }}>
                  {RESPONSE_ORDER.map(r => {
                    const v = d.responses[r]?.value || 0
                    return v > 0 ? <span key={r} className="seg" style={{ flex: v, background: RESPONSE[r].color }} /> : null
                  })}
                </span>
              </span>
              <span className="barlist-value">{totals[i]}{hasSuppressed ? '*' : ''}</span>
            </li>
          )
        })}
      </ul>
      <p className="muted small">Hover a bar for the breakdown. * includes categories with fewer than {k} patients, which are suppressed and not drawn.</p>
    </div>
  )
}
