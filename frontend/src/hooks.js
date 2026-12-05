import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from './api'

/** Loads data from the API; returns { data, error, loading, reload }. Pass null to skip. */
export function useApi(path, deps = []) {
  const [state, setState] = useState({ data: null, error: null, loading: !!path })
  const seq = useRef(0)
  const load = useCallback(async (quiet = false) => {
    if (!path) return
    const id = ++seq.current
    if (!quiet) setState(s => ({ ...s, loading: true, error: null }))
    try {
      const data = await api(path)
      if (id === seq.current) setState({ data, error: null, loading: false })
    } catch (error) {
      if (id === seq.current) setState(s => ({ ...s, error, loading: false }))
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [path, ...deps])
  useEffect(() => { load() }, [load])
  return { ...state, reload: load }
}

/** Calls fn every `ms` while `active` is true. */
export function useInterval(fn, ms, active) {
  const saved = useRef(fn)
  useEffect(() => { saved.current = fn }, [fn])
  useEffect(() => {
    if (!active) return
    const id = setInterval(() => saved.current(), ms)
    return () => clearInterval(id)
  }, [ms, active])
}

/**
 * Calls the async fn every `ms` while `active` is true, waiting for each call to finish before scheduling the next,
 * so a slow server is never sent overlapping requests (whose replies would supersede each other).
 */
export function usePolling(fn, ms, active) {
  const saved = useRef(fn)
  useEffect(() => { saved.current = fn }, [fn])
  useEffect(() => {
    if (!active) return
    let stopped = false
    let timer
    const tick = async () => {
      try { await saved.current() } catch { /* errors are shown by the caller's state */ }
      if (!stopped) timer = setTimeout(tick, ms)
    }
    timer = setTimeout(tick, ms)
    return () => { stopped = true; clearTimeout(timer) }
  }, [ms, active])
}

/** Width of an element, kept up to date with ResizeObserver. */
export function useWidth() {
  const ref = useRef(null)
  const [width, setWidth] = useState(0)
  useEffect(() => {
    if (!ref.current) return
    const ro = new ResizeObserver(entries => setWidth(Math.floor(entries[0].contentRect.width)))
    ro.observe(ref.current)
    return () => ro.disconnect()
  }, [])
  return [ref, width]
}
