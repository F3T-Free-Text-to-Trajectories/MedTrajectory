// Shared labels, colours and formatting helpers.

// Categorical slots (fixed order, validated palette) assigned to drug classes by identity.
export const CLASS_COLORS = {
  ANTIPSYCHOTIC: '#2a78d6',
  ANTIDEPRESSANT: '#eb6834',
  MOOD_STABILISER: '#1baf7a',
  ANXIOLYTIC_HYPNOTIC: '#eda100',
  ANTICHOLINERGIC: '#e87ba4',
  OTHER: '#008300'
}

export const CLASS_LABELS = {
  ANTIPSYCHOTIC: 'Antipsychotic',
  ANTIDEPRESSANT: 'Antidepressant',
  MOOD_STABILISER: 'Mood stabiliser',
  ANXIOLYTIC_HYPNOTIC: 'Anxiolytic / hypnotic',
  ANTICHOLINERGIC: 'Anticholinergic',
  OTHER: 'Other'
}

export const classColor = c => CLASS_COLORS[c] || CLASS_COLORS.OTHER
export const classLabel = c => CLASS_LABELS[c] || c

// Treatment response uses the reserved status palette and always ships with a text label.
export const RESPONSE = {
  GOOD: { label: 'Good response', short: 'Good', color: '#0ca30c', icon: '▲' },
  PARTIAL: { label: 'Partial response', short: 'Partial', color: '#fab219', icon: '◆' },
  NONE: { label: 'No response', short: 'None', color: '#ec835a', icon: '▼' },
  WORSENING: { label: 'Worsening / relapse', short: 'Worsening', color: '#d03b3b', icon: '✕' }
}

export const PATTERN = {
  FAILURE_INEFFECTIVE: { label: 'Failure: inadequate response', color: '#d03b3b' },
  FAILURE_INTOLERANCE: { label: 'Failure: intolerance', color: '#ec835a' },
  FAILURE_MIXED: { label: 'Failure: response and tolerability', color: '#d03b3b' },
  SWITCH_NON_ADHERENCE: { label: 'Switch after non-adherence', color: '#52514e' },
  SWITCH_UNSPECIFIED: { label: 'Switch, reason not documented', color: '#8a8984' },
  TRS_CRITERIA_MET: { label: 'Treatment-resistance criteria met', color: '#6250d6' },
  CLOZAPINE_STARTED: { label: 'Clozapine started', color: '#1c5cab' }
}

export const ACTION_LABELS = {
  START: 'Started', STOP: 'Stopped', INCREASE: 'Dose increased', DECREASE: 'Dose reduced',
  CONTINUE: 'Continued', SWITCH_FROM: 'Switched from', SWITCH_TO: 'Switched to', MENTION: 'Mentioned'
}

export const CERTAINTY_LABELS = {
  CURRENT: 'Current', HISTORICAL: 'Historical', HYPOTHETICAL: 'Hypothetical / planned', NEGATED: 'Not taking / declined'
}

export const REASON_LABELS = {
  ADVERSE_EFFECT: 'adverse effects', INEFFECTIVE: 'inadequate response', NON_ADHERENCE: 'non-adherence',
  PATIENT_CHOICE: 'patient choice', UNKNOWN: 'reason not documented'
}

export const END_LABELS = {
  STOPPED: 'Stopped', SWITCHED: 'Switched', LAPSED: 'No further evidence (lapsed)', ONGOING: 'Ongoing at end of follow-up'
}

const DATE_FMT = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short', year: 'numeric' })
export function fmtDate(d) {
  if (!d) return '–'
  const date = typeof d === 'string' ? new Date(d.length === 10 ? d + 'T00:00:00Z' : d) : d
  return isNaN(date) ? String(d) : DATE_FMT.format(date)
}

export function fmtDateTime(d) {
  if (!d) return '–'
  return new Date(d).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' })
}

/** Renders a suppressed-count object {value, suppressed} as text. */
export function fmtCount(c, k) {
  if (c == null) return '–'
  if (typeof c === 'number') return c.toLocaleString('en-GB')
  if (c.suppressed) return `<${k ?? ''}`
  return c.value == null ? '–' : c.value.toLocaleString('en-GB')
}

export const countValue = c => (c == null ? 0 : typeof c === 'number' ? c : c.value ?? 0)

export function fmtDays(d) {
  if (d == null) return '–'
  if (d >= 730) return `${(d / 365.25).toFixed(1)} years`
  if (d >= 60) return `${Math.round(d / 30.44)} months`
  return `${d} days`
}

export function daysBetween(a, b) {
  return Math.round((new Date(b) - new Date(a)) / 86400000) + 1
}

export const pct = (n, d) => (d ? `${Math.round((100 * n) / d)}%` : '–')
