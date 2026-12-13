import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import {
  getRedirectResult,
  GoogleAuthProvider,
  onAuthStateChanged,
  signInWithPopup,
  signInWithRedirect,
  signOut as firebaseSignOut,
  type User,
} from 'firebase/auth'
import { auth, firebaseConfigured } from '../lib/firebase.ts'
import * as lib from '../lib/library.ts'
import type { UserPlaylist } from '../lib/library.ts'
import type { ListeningEvent, NotInterested } from '../lib/recommend.ts'
import type { Track } from '../lib/types.ts'
import { toast } from './toast.tsx'

interface Session {
  configured: boolean
  user: User | null
  /** True until Firebase has told us whether someone is signed in. */
  loading: boolean
  playlists: UserPlaylist[]
  events: ListeningEvent[]
  notInterested: NotInterested[]
  signIn: () => Promise<void>
  signOut: () => Promise<void>
  createPlaylist: (title: string, tracks?: Track[]) => Promise<string | null>
  renamePlaylist: (id: string, title: string) => Promise<void>
  deletePlaylist: (id: string) => Promise<void>
  addToPlaylist: (id: string, tracks: Track[]) => Promise<void>
  removeFromPlaylist: (id: string, trackId: string) => Promise<void>
  moveInPlaylist: (id: string, from: number, to: number) => Promise<void>
  recordListening: (track: Track, startedAt: number, playedMs: number, completed: boolean) => void
  markNotInterested: (track: Track, artist: string | null) => Promise<void>
  /** Clears listening history and feedback. Resolves to whether it worked. */
  resetTaste: () => Promise<boolean>
}

const SessionContext = createContext<Session | null>(null)

export function SessionProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null)
  const [loading, setLoading] = useState(firebaseConfigured)
  const [playlists, setPlaylists] = useState<UserPlaylist[]>([])
  const [events, setEvents] = useState<ListeningEvent[]>([])
  const [notInterested, setNotInterested] = useState<NotInterested[]>([])
  const [resetAt, setResetAt] = useState(0)

  useEffect(() => {
    if (!auth) return
    // Coming back from the redirect fallback (phones that block popups): finish that sign-in, and
    // say so if it failed instead of silently landing signed out.
    getRedirectResult(auth).catch((error: unknown) => {
      console.error('sign-in redirect', error)
      toast('Sign-in failed')
    })
    return onAuthStateChanged(auth, (next) => {
      setUser(next)
      setLoading(false)
    })
  }, [])

  useEffect(() => {
    if (!user) {
      setPlaylists([])
      setEvents([])
      setNotInterested([])
      setResetAt(0)
      return
    }
    const fail = (what: string) => (error: Error) => {
      console.error(what, error)
      toast(`Couldn't load ${what}`)
    }
    const subs = [
      lib.watchPlaylists(user.uid, setPlaylists, fail('playlists')),
      lib.watchListening(user.uid, setEvents, fail('history')),
      lib.watchNotInterested(user.uid, setNotInterested, fail('feedback')),
      lib.watchTasteReset(user.uid, setResetAt, fail('settings')),
    ]
    return () => subs.forEach((unsubscribe) => unsubscribe())
  }, [user])

  // A phone that has not synced since a reset can still push older history; it doesn't count.
  const liveEvents = useMemo(() => (resetAt ? events.filter((e) => e.startedAt >= resetAt) : events), [events, resetAt])
  const liveRejections = useMemo(
    () => (resetAt ? notInterested.filter((n) => n.createdAt >= resetAt) : notInterested),
    [notInterested, resetAt],
  )

  const session = useMemo<Session>(() => {
    const uid = user?.uid
    const find = (id: string) => playlists.find((p) => p.id === id)
    const guard = async (label: string, work: () => Promise<void>) => {
      try {
        await work()
      } catch (error) {
        console.error(label, error)
        toast(`${label} failed`)
      }
    }
    const edit = (id: string, label: string, change: (p: UserPlaylist) => UserPlaylist) =>
      guard(label, async () => {
        const current = find(id)
        if (!uid || !current) return
        await lib.savePlaylist(uid, { ...change(current), updatedAt: Date.now() })
      })

    return {
      configured: firebaseConfigured,
      user,
      loading,
      playlists,
      events: liveEvents,
      notInterested: liveRejections,
      signIn: async () => {
        if (!auth) return
        const provider = new GoogleAuthProvider()
        const report = (error: unknown) => {
          const code = (error as { code?: string }).code
          console.error('sign-in', error)
          toast(
            code === 'auth/unauthorized-domain'
              ? `Sign-in isn't allowed on ${window.location.hostname} yet — add it under Firebase → Authentication → Authorized domains`
              : 'Sign-in failed',
          )
        }
        try {
          await signInWithPopup(auth, provider)
        } catch (error) {
          const code = (error as { code?: string }).code
          // Popups are blocked in some mobile browsers and in-app webviews; redirect works there.
          if (code === 'auth/popup-blocked' || code === 'auth/operation-not-supported-in-this-environment') {
            await signInWithRedirect(auth, provider).catch(report)
          } else if (code !== 'auth/popup-closed-by-user' && code !== 'auth/cancelled-popup-request') {
            report(error)
          }
        }
      },
      signOut: async () => {
        if (auth) await firebaseSignOut(auth)
      },
      createPlaylist: async (title, tracks = []) => {
        if (!uid) return null
        try {
          const id = await lib.createPlaylist(uid, title.trim() || 'New playlist', tracks)
          toast(`Created “${title}”`)
          return id
        } catch (error) {
          console.error('create playlist', error)
          toast('Creating the playlist failed')
          return null
        }
      },
      renamePlaylist: (id, title) => edit(id, 'Rename', (p) => ({ ...p, title: title.trim() || p.title })),
      deletePlaylist: (id) =>
        guard('Delete', async () => {
          if (uid) await lib.deletePlaylist(uid, id)
        }),
      addToPlaylist: async (id, tracks) => {
        const target = find(id)
        const fresh = tracks.filter((t) => !target?.tracks.some((existing) => existing.id === t.id))
        if (target && fresh.length === 0) {
          toast(`Already in “${target.title}”`)
          return
        }
        await edit(id, 'Add', (p) => ({ ...p, tracks: [...p.tracks, ...fresh] }))
        if (target) toast(`Added to “${target.title}”`)
      },
      removeFromPlaylist: (id, trackId) =>
        edit(id, 'Remove', (p) => ({ ...p, tracks: p.tracks.filter((t) => t.id !== trackId) })),
      moveInPlaylist: (id, from, to) =>
        edit(id, 'Reorder', (p) => {
          const tracks = [...p.tracks]
          const [moved] = tracks.splice(from, 1)
          tracks.splice(to, 0, moved)
          return { ...p, tracks }
        }),
      recordListening: (track, startedAt, playedMs, completed) => {
        if (!uid || playedMs < 1000) return
        lib.recordListening(uid, track, startedAt, playedMs, completed).catch((error) => console.error('listening', error))
      },
      markNotInterested: (track, artist) =>
        guard('Feedback', async () => {
          if (!uid) return
          await lib.markNotInterested(uid, track, artist)
          toast('Got it — fewer like this')
        }),
      resetTaste: async () => {
        if (!uid) return false
        try {
          await lib.resetTaste(uid)
          toast('Recommendations reset')
          return true
        } catch (error) {
          console.error('reset taste', error)
          toast('Resetting recommendations failed')
          return false
        }
      },
    }
  }, [user, loading, playlists, liveEvents, liveRejections])

  return <SessionContext.Provider value={session}>{children}</SessionContext.Provider>
}

export function useSession(): Session {
  const session = useContext(SessionContext)
  if (!session) throw new Error('useSession outside SessionProvider')
  return session
}
