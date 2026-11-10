import { useEffect, useMemo, useState } from 'react'
import { useOutletContext } from 'react-router-dom'
import { api } from '../api'
import { useApi } from '../hooks'
import { Card, ErrorBox, Spinner, Swatch } from '../components/ui'
import { classColor, classLabel } from '../format'
import { can } from './ProjectShell'

/** Select which ontology medications are analysed in this project. */
export default function ScopePage() {
  const { project, reloadProject } = useOutletContext()
  const editable = can(project, 'OWNER')
  const ontology = useApi('/ontology')
  const scope = useApi(`/projects/${project.id}/scope`)
  const [selected, setSelected] = useState(new Set())
  const [filter, setFilter] = useState('')
  const [saved, setSaved] = useState(null)
  const [error, setError] = useState(null)

  useEffect(() => { if (scope.data) setSelected(new Set(scope.data.conceptIds)) }, [scope.data])

  const groups = useMemo(() => {
    const g = new Map()
    for (const c of ontology.data || []) {
      if (!c.active && !selected.has(c.id)) continue
      const f = filter.toLowerCase()
      if (f && !c.name.toLowerCase().includes(f) && !c.synonyms.some(s => s.toLowerCase().includes(f))) continue
      if (!g.has(c.drugClass)) g.set(c.drugClass, [])
      g.get(c.drugClass).push(c)
    }
    return [...g.entries()]
  }, [ontology.data, filter, selected])

  if (ontology.error || scope.error) return <ErrorBox error={ontology.error || scope.error} />
  if (!ontology.data || !scope.data) return <Spinner />

  const toggle = id => {
    const s = new Set(selected)
    s.has(id) ? s.delete(id) : s.add(id)
    setSelected(s)
    setSaved(null)
  }
  const setGroup = (items, on) => {
    const s = new Set(selected)
    items.forEach(c => (on ? s.add(c.id) : s.delete(c.id)))
    setSelected(s)
    setSaved(null)
  }
  const dirty = scope.data.conceptIds.length !== selected.size || scope.data.conceptIds.some(id => !selected.has(id))

  const save = async () => {
    setError(null)
    try {
      const res = await api(`/projects/${project.id}/scope`, { method: 'PUT', body: { conceptIds: [...selected] } })
      setSaved(res)
      scope.reload(true)
      reloadProject()
    } catch (e) { setError(e) }
  }

  return (
    <div className="stack">
      <Card title="Medication scope"
            subtitle={`${selected.size} medications selected (scope version ${scope.data.scopeVersion}). Only these are extracted from notes and included in analytics.`}
            actions={editable && <button className="btn btn-primary" disabled={!dirty} onClick={save}>Save scope</button>}>
        {saved && (
          <div className="alert alert-info">
            Scope saved. Analytics now use the new scope. To extract newly added medications from existing notes,
            re-run extraction from the Data &amp; pipeline tab.
          </div>
        )}
        <ErrorBox error={error} />
        {!editable && <p className="muted small">Only project owners can change the scope.</p>}
        <input className="filter-input" placeholder="Filter medications or brand names" value={filter}
               onChange={e => setFilter(e.target.value)} aria-label="Filter medications" />
        <div className="scope-groups">
          {groups.map(([cls, items]) => {
            const n = items.filter(c => selected.has(c.id)).length
            return (
              <fieldset key={cls} className="scope-group" disabled={!editable}>
                <legend>
                  <Swatch color={classColor(cls)} />{classLabel(cls)} <span className="muted small">{n}/{items.length}</span>
                  {editable && <span className="group-actions">
                    <button type="button" className="link" onClick={() => setGroup(items, true)}>all</button>
                    <button type="button" className="link" onClick={() => setGroup(items, false)}>none</button>
                  </span>}
                </legend>
                {items.map(c => (
                  <label key={c.id} className="check" title={c.synonyms.join(', ')}>
                    <input type="checkbox" checked={selected.has(c.id)} onChange={() => toggle(c.id)} />
                    <span>{c.name}{c.atcCode && <span className="muted small"> {c.atcCode}</span>}
                      {c.subClass && <span className="muted small"> · {c.subClass}</span>}</span>
                  </label>
                ))}
              </fieldset>
            )
          })}
        </div>
      </Card>
    </div>
  )
}
