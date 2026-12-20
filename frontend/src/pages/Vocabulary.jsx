import { useMemo, useState } from 'react'
import { api } from '../api'
import { useAuth } from '../auth'
import { useApi } from '../hooks'
import { Badge, Card, ConfirmButton, Dialog, ErrorBox, Spinner } from '../components/ui'

/**
 * Side effects and treatment responses: the vocabulary every extractor matches (docs/EDITABLE-CONCEPTS.md).
 * Anyone can read it; administrators change it for the whole deployment.
 */
export function VocabularyTab({ kind }) {
  const { user } = useAuth()
  const { data, error } = useApi('/vocabulary')
  const [vocab, setVocab] = useState(null)
  const [filter, setFilter] = useState('')
  const [adding, setAdding] = useState(false)
  const [addError, setAddError] = useState(null)
  const [actionError, setActionError] = useState(null)
  const current = vocab || data
  const sideEffects = kind === 'SIDE_EFFECT'

  const rows = useMemo(() => (current?.concepts || []).filter(c => c.kind === kind && (!filter
    || [c.label, c.id, c.definition, ...c.phrases.map(p => p.text)].some(s => s && s.toLowerCase().includes(filter.toLowerCase())))),
  [current, kind, filter])

  /** Runs a change; the API answers with the whole vocabulary. A refusal is shown where it was asked (onError), else above the table. */
  const change = async (path, method, body, onError) => {
    setActionError(null)
    try {
      setVocab(await api(path, { method, body }))
      return true
    } catch (err) {
      (onError || setActionError)(err)
      return false
    }
  }

  return (
    <div className="stack">
      {user.admin && sideEffects &&
        <div className="row-actions"><button className="btn btn-primary" onClick={() => { setAddError(null); setAdding(true) }}>Add side effect</button></div>}
      {adding && <NewSideEffect error={addError} onClose={() => setAdding(false)}
                                onSave={async body => {
                                  setAddError(null)
                                  if (await change('/vocabulary/side-effects', 'POST', body, setAddError)) setAdding(false)
                                }} />}
      <Card subtitle={sideEffects
        ? 'The side effects found in notes and the phrases that find them. A side effect a note names that is not listed here is kept as "Other: …".'
        : 'The four response categories are fixed, because treatment failure and resistance depend on them; the phrases that find them can change.'}>
        <p className="muted small">
          Changes apply to the whole deployment, for notes extracted from then on: re-extract a project to update its existing results.
          Built-in patterns can be switched off but not removed.{current && <> Vocabulary version {current.version}.</>}
        </p>
        <div className="filters">
          <input placeholder={sideEffects ? 'Search side effects and phrases' : 'Search responses and phrases'}
                 value={filter} onChange={e => setFilter(e.target.value)} aria-label="Search vocabulary" />
        </div>
        <ErrorBox error={error || actionError} />
        {!current ? <Spinner /> : (
          <div className="table-scroll">
            <table className="table">
              <thead><tr><th>{sideEffects ? 'Side effect' : 'Response'}</th><th>Phrases and patterns</th>{user.admin && <th />}</tr></thead>
              <tbody>
                {rows.map(c => <ConceptRow key={c.id} c={c} admin={user.admin} change={change} />)}
              </tbody>
            </table>
          </div>
        )}
      </Card>
    </div>
  )
}

function ConceptRow({ c, admin, change }) {
  const [editing, setEditing] = useState(false)
  const [label, setLabel] = useState(c.label)
  const [definition, setDefinition] = useState(c.definition || '')
  const [phrase, setPhrase] = useState(null)              // null: the add-phrase box is closed
  const [rowError, setRowError] = useState(null)
  const base = `/vocabulary/concepts/${encodeURIComponent(c.id)}`

  const save = async e => {
    e.preventDefault()
    const body = { definition }
    if (!c.system) body.label = label
    setRowError(null)
    if (await change(base, 'PUT', body, setRowError)) setEditing(false)
  }
  const addPhrase = async e => {
    e.preventDefault()
    setRowError(null)
    if (phrase.trim() && await change(`${base}/phrases`, 'POST', { text: phrase }, setRowError)) setPhrase(null)
  }

  return (
    <tr className={c.active ? undefined : 'muted'}>
      <td>
        {editing ? (
          <form className="form" onSubmit={save}>
            {!c.system && <label>Label<input value={label} onChange={e => setLabel(e.target.value)} required minLength={3} maxLength={100} /></label>}
            <label>Definition<textarea rows={2} value={definition} onChange={e => setDefinition(e.target.value)} /></label>
            <div className="row-actions">
              <button className="btn btn-primary btn-sm">Save</button>
              <button type="button" className="btn btn-ghost btn-sm" onClick={() => { setEditing(false); setLabel(c.label); setDefinition(c.definition || '') }}>Cancel</button>
            </div>
            {!c.system && <p className="muted small">The label can change only until a note or dictionary release uses it.</p>}
          </form>
        ) : (
          <>
            <b>{c.label}</b> {c.system ? <Badge>Built-in</Badge> : <Badge tone="blue">Added</Badge>}
            {!c.active && <> <Badge tone="amber">Inactive</Badge></>}
            <div className="muted small">{c.id}</div>
            {c.definition && <div className="small">{c.definition}</div>}
          </>
        )}
      </td>
      <td>
        <div className="vocab-phrases">
          {c.phrases.map(p => <Phrase key={p.id} p={p} admin={admin} change={change} />)}
          {admin && c.active && phrase === null &&
            <button className="btn btn-ghost btn-sm" onClick={() => { setPhrase(''); setRowError(null) }}>+ Phrase</button>}
        </div>
        {phrase !== null && (
          <form className="inline-form" onSubmit={addPhrase}>
            <input autoFocus value={phrase} onChange={e => setPhrase(e.target.value)} placeholder="e.g. dry mouth"
                   aria-label={`Add a phrase for ${c.label}`} maxLength={100} />
            <button className="btn btn-sm" disabled={!phrase.trim()}>Add</button>
            <button type="button" className="btn btn-ghost btn-sm" onClick={() => { setPhrase(null); setRowError(null) }}>Cancel</button>
          </form>
        )}
        <ErrorBox error={rowError} />
      </td>
      {admin && (
        <td className="num">
          <div className="row-actions">
            {!editing && <button className="btn btn-ghost btn-sm" onClick={() => setEditing(true)}>Edit</button>}
            {!c.system && (c.active
              ? <ConfirmButton className="btn btn-ghost btn-sm" confirmText="Deactivate" onConfirm={() => change(`${base}/active`, 'PUT', { active: false })}>Deactivate</ConfirmButton>
              : <button className="btn btn-ghost btn-sm" onClick={() => change(`${base}/active`, 'PUT', { active: true })}>Reactivate</button>)}
            {!c.system && <ConfirmButton className="btn btn-ghost btn-sm" confirmText="Delete" onConfirm={() => change(base, 'DELETE')}>Delete</ConfirmButton>}
          </div>
        </td>
      )}
    </tr>
  )
}

function Phrase({ p, admin, change }) {
  const pattern = p.type === 'PATTERN'
  const title = pattern ? 'Built-in pattern (a regular expression from the code)' : 'Phrase added by an administrator'
  return (
    <span className={`vocab-phrase${p.active ? '' : ' off'}${pattern ? ' pattern' : ''}`} title={p.active ? title : `${title}: switched off`}>
      {pattern ? <code>{p.text}</code> : p.text}
      {admin && (pattern || !p.active
        ? <button className="vocab-x" aria-label={`${p.active ? 'Switch off' : 'Switch on'} ${p.text}`} title={p.active ? 'Switch off' : 'Switch on'}
                  onClick={() => change(`/vocabulary/phrases/${p.id}/active`, 'PUT', { active: !p.active })}>{p.active ? '⏻' : '↺'}</button>
        : <button className="vocab-x" aria-label={`Remove ${p.text}`} title="Remove"
                  onClick={() => change(`/vocabulary/phrases/${p.id}`, 'DELETE')}>×</button>)}
    </span>
  )
}

function NewSideEffect({ error, onClose, onSave }) {
  const [label, setLabel] = useState('')
  const [definition, setDefinition] = useState('')
  const [phrases, setPhrases] = useState('')
  const submit = e => {
    e.preventDefault()
    onSave({ label, definition, phrases: phrases.split(',').map(s => s.trim()).filter(Boolean) })
  }
  return (
    <Dialog title="Add side effect" onClose={onClose} wide>
      <form className="form form-grid" onSubmit={submit}>
        <label>Label<input value={label} onChange={e => setLabel(e.target.value)} required minLength={3} maxLength={100} placeholder="e.g. Hiccups" /></label>
        <label>Definition (optional)<input value={definition} onChange={e => setDefinition(e.target.value)} placeholder="What clinicians mean by it" /></label>
        <label className="span-2">Phrases that find it in notes (comma-separated)
          <input value={phrases} onChange={e => setPhrases(e.target.value)} required placeholder="hiccup, singultus" />
        </label>
        <p className="muted small span-2">Phrases are matched as typed, ignoring case, with any spacing or hyphens between words and an optional plural
          "s". A phrase another side effect or response already finds, or one containing a medication name, is refused.</p>
        <ErrorBox error={error} />
        <div className="row-actions span-2">
          <button className="btn btn-primary">Add side effect</button>
          <button type="button" className="btn btn-ghost" onClick={onClose}>Cancel</button>
        </div>
      </form>
    </Dialog>
  )
}
