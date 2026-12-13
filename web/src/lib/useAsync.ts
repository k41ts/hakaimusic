import { useEffect, useState } from 'react'

const cache = new Map<string, { at: number; value: unknown }>()
const TTL = 10 * 60 * 1000

/**
 * Fetch with an in-memory cache keyed by [key], so moving between pages does not refetch shelves
 * that were loaded a minute ago. `key === null` means "nothing to load yet".
 */
export function useAsync<T>(key: string | null, load: (signal: AbortSignal) => Promise<T>) {
  const hit = key ? (cache.get(key) as { at: number; value: T } | undefined) : undefined
  const fresh = hit && Date.now() - hit.at < TTL ? hit.value : undefined
  const [state, setState] = useState<{ key: string | null; data?: T; error?: Error }>({ key, data: fresh })

  useEffect(() => {
    if (!key) return
    const cached = cache.get(key)
    if (cached && Date.now() - cached.at < TTL) {
      setState({ key, data: cached.value as T })
      return
    }
    const controller = new AbortController()
    setState({ key })
    load(controller.signal)
      .then((data) => {
        cache.set(key, { at: Date.now(), value: data })
        setState({ key, data })
      })
      .catch((error: Error) => {
        if (!controller.signal.aborted) setState({ key, error })
      })
    return () => controller.abort()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key])

  const current = state.key === key ? state : { key, data: fresh }
  return { data: current.data, error: current.error, loading: !!key && !current.data && !current.error }
}
