import { useCallback, useEffect, useState } from 'react'
import { useAuth } from 'react-oidc-context'
import { api } from '../api/client'

export function useToken() {
  return useAuth().user?.access_token ?? ''
}

/** Loads a path, optionally polling: saga steps finish a moment after the request that started them. */
export function useLoad<T>(path: string | null, everyMs?: number) {
  const token = useToken()
  const [state, setState] = useState<{ path: string; data?: T; error?: string }>()
  const [tick, setTick] = useState(0)

  useEffect(() => {
    if (!path || !token) return
    let stale = false
    api<T>(token, path).then(
      (data) => !stale && setState({ path, data }),
      // A failed poll keeps what was already shown: a blip must not unmount a form or a call.
      (e: Error) => !stale && setState((old) => ({ path, data: old?.path === path ? old.data : undefined, error: e.message })),
    )
    return () => {
      stale = true
    }
  }, [path, token, tick])

  useEffect(() => {
    if (!everyMs) return
    const timer = setInterval(() => setTick((t) => t + 1), everyMs)
    return () => clearInterval(timer)
  }, [everyMs])

  const reload = useCallback(() => setTick((t) => t + 1), [])
  const current = state?.path === path ? state : undefined
  return { data: current?.data, error: current?.error, reload }
}

/** Runs a write and keeps its outcome for the page to show. */
export function useAction() {
  const token = useToken()
  const [error, setError] = useState<string>()
  const [done, setDone] = useState<string>()
  const [busy, setBusy] = useState(false)

  const run = async (path: string, method: string, body?: unknown, success?: string) => {
    setBusy(true)
    setError(undefined)
    setDone(undefined)
    try {
      await api(token, path, method, body)
      setDone(success)
      return true
    } catch (e) {
      setError((e as Error).message)
      return false
    } finally {
      setBusy(false)
    }
  }
  return { run, error, done, busy }
}
