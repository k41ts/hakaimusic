/**
 * The sleep timer: pauses after a while, or when the song playing now ends. It only pauses, so the
 * queue and the place in the song are still there afterwards. The phone app has the same choices.
 */
import { useSyncExternalStore } from 'react'

export type SleepTimer = { kind: 'off' } | { kind: 'at'; endsAt: number } | { kind: 'endOfSong'; trackId: string }

let state: SleepTimer = { kind: 'off' }
const listeners = new Set<() => void>()

function set(next: SleepTimer) {
  state = next
  listeners.forEach((listener) => listener())
}

export const sleepTimer = {
  minutes: (minutes: number) => set({ kind: 'at', endsAt: Date.now() + minutes * 60_000 }),
  endOfSong: (trackId: string) => set({ kind: 'endOfSong', trackId }),
  off: () => set({ kind: 'off' }),
  current: () => state,
}

export function useSleepTimer(): SleepTimer {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => state,
  )
}

/** "23 min", "End of song", or null when off. */
export function sleepLabel(timer: SleepTimer, now: number): string | null {
  if (timer.kind === 'off') return null
  if (timer.kind === 'endOfSong') return 'End of song'
  return `${Math.max(1, Math.ceil((timer.endsAt - now) / 60_000))} min`
}
