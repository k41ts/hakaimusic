/**
 * Every Firestore read and write the web app makes — the web twin of FirestoreUserDataSource.
 *
 * The schema is the contract with the Android app and is matched field for field:
 *
 *   users/{uid}/playlists/{uuid}        title, createdAt, updatedAt, trackIds[], tracks[]
 *   users/{uid}/listeningEvents/{uuid}  trackId, startedAt, playDurationMs, completed, track
 *   users/{uid}/notInterested/{uuid}    trackId, artist, createdAt, section
 *   users/{uid}/deletions/{entityId}    entityType, deletedAt
 *   users/{uid}                         tasteResetAt (history before it no longer counts)
 *
 * Android resolves playlist conflicts last-write-wins on `updatedAt` and honours tombstones, so
 * every playlist edit here bumps `updatedAt`, and a delete writes the tombstone and removes the
 * document in one batch — exactly what the Android push does.
 */
import {
  collection,
  doc,
  getDocs,
  limit,
  onSnapshot,
  orderBy,
  query,
  setDoc,
  where,
  writeBatch,
  type Unsubscribe,
} from 'firebase/firestore'
import { db } from './firebase.ts'
import type { ListeningEvent, NotInterested } from './recommend.ts'
import type { Track } from './types.ts'

export interface UserPlaylist {
  id: string
  title: string
  createdAt: number
  updatedAt: number
  tracks: Track[]
}

const TYPE_PLAYLIST = 'playlist'
const TYPE_NOT_INTERESTED = 'not_interested'

function requireDb() {
  if (!db) throw new Error('Firebase is not configured')
  return db
}

const col = (uid: string, name: string) => collection(requireDb(), 'users', uid, name)

/** The stored track shape: nulls explicit, nothing else, so Android's toCloudTrack reads it. */
function toCloudTrack(track: Track): Record<string, unknown> {
  return {
    id: track.id,
    title: track.title,
    artist: track.artist ?? null,
    channelId: track.channelId ?? null,
    thumbnailUrl: track.thumbnailUrl ?? null,
    durationMs: track.durationMs ?? null,
  }
}

function fromCloudTrack(raw: unknown): Track | null {
  if (typeof raw !== 'object' || raw === null) return null
  const map = raw as Record<string, unknown>
  if (typeof map.id !== 'string') return null
  return {
    id: map.id,
    title: typeof map.title === 'string' ? map.title : map.id,
    artist: typeof map.artist === 'string' ? map.artist : null,
    channelId: typeof map.channelId === 'string' ? map.channelId : null,
    thumbnailUrl: typeof map.thumbnailUrl === 'string' ? map.thumbnailUrl : `https://i.ytimg.com/vi/${map.id}/hqdefault.jpg`,
    durationMs: typeof map.durationMs === 'number' ? map.durationMs : null,
  }
}

function dedupe(tracks: Track[]): Track[] {
  const seen = new Set<string>()
  return tracks.filter((t) => (seen.has(t.id) ? false : (seen.add(t.id), true)))
}

export function watchPlaylists(uid: string, onChange: (playlists: UserPlaylist[]) => void, onError: (e: Error) => void): Unsubscribe {
  return onSnapshot(
    col(uid, 'playlists'),
    (snapshot) => {
      const playlists = snapshot.docs.flatMap((document) => {
        const data = document.data()
        if (typeof data.title !== 'string') return []
        const byId = new Map<string, Track>()
        for (const raw of Array.isArray(data.tracks) ? data.tracks : []) {
          const track = fromCloudTrack(raw)
          if (track) byId.set(track.id, track)
        }
        // trackIds carries the order; tracks carries the metadata.
        const ids: string[] = Array.isArray(data.trackIds) ? data.trackIds.filter((x: unknown) => typeof x === 'string') : []
        const ordered = ids.map((id) => byId.get(id) ?? fromCloudTrack({ id })!).filter(Boolean)
        return [
          {
            id: document.id,
            title: data.title,
            createdAt: typeof data.createdAt === 'number' ? data.createdAt : 0,
            updatedAt: typeof data.updatedAt === 'number' ? data.updatedAt : 0,
            tracks: dedupe(ordered),
          },
        ]
      })
      playlists.sort((a, b) => b.updatedAt - a.updatedAt)
      onChange(playlists)
    },
    onError,
  )
}

export async function savePlaylist(uid: string, playlist: UserPlaylist): Promise<void> {
  const tracks = dedupe(playlist.tracks)
  await setDoc(doc(col(uid, 'playlists'), playlist.id), {
    title: playlist.title,
    createdAt: playlist.createdAt,
    updatedAt: playlist.updatedAt,
    trackIds: tracks.map((t) => t.id),
    tracks: tracks.map(toCloudTrack),
  })
}

export async function createPlaylist(uid: string, title: string, tracks: Track[] = []): Promise<string> {
  const now = Date.now()
  const id = crypto.randomUUID()
  await savePlaylist(uid, { id, title, createdAt: now, updatedAt: now, tracks })
  return id
}

export async function deletePlaylist(uid: string, playlistId: string): Promise<void> {
  const batch = writeBatch(requireDb())
  batch.set(doc(col(uid, 'deletions'), playlistId), { entityType: TYPE_PLAYLIST, deletedAt: Date.now() })
  batch.delete(doc(col(uid, 'playlists'), playlistId))
  await batch.commit()
}

/** The newest events only: the log is append-only and grows forever. */
export function watchListening(uid: string, onChange: (events: ListeningEvent[]) => void, onError: (e: Error) => void): Unsubscribe {
  return onSnapshot(
    query(col(uid, 'listeningEvents'), orderBy('startedAt', 'desc'), limit(500)),
    (snapshot) => {
      onChange(
        snapshot.docs.flatMap((document) => {
          const data = document.data()
          if (typeof data.trackId !== 'string' || typeof data.startedAt !== 'number') return []
          return [
            {
              id: document.id,
              trackId: data.trackId,
              startedAt: data.startedAt,
              playDurationMs: typeof data.playDurationMs === 'number' ? data.playDurationMs : 0,
              completed: data.completed === true,
              track: fromCloudTrack(data.track),
            },
          ]
        }),
      )
    },
    onError,
  )
}

/** Most events one Wrapped reads: a year of heavy listening, capped to bound the read. */
const WRAPPED_LIMIT = 6000

/** Every play since `since`, oldest first, for Wrapped. Unlike the live watch, it is not capped at 500. */
export async function loadListening(uid: string, since: number): Promise<ListeningEvent[]> {
  const snapshot = await getDocs(
    query(col(uid, 'listeningEvents'), where('startedAt', '>=', since), orderBy('startedAt', 'asc'), limit(WRAPPED_LIMIT)),
  )
  return snapshot.docs.flatMap((document) => {
    const data = document.data()
    if (typeof data.trackId !== 'string' || typeof data.startedAt !== 'number') return []
    return [
      {
        id: document.id,
        trackId: data.trackId,
        startedAt: data.startedAt,
        playDurationMs: typeof data.playDurationMs === 'number' ? data.playDurationMs : 0,
        completed: data.completed === true,
        track: fromCloudTrack(data.track),
      },
    ]
  })
}

export async function recordListening(uid: string, track: Track, startedAt: number, playDurationMs: number, completed: boolean) {
  await setDoc(doc(col(uid, 'listeningEvents'), crypto.randomUUID()), {
    trackId: track.id,
    startedAt,
    playDurationMs: Math.round(playDurationMs),
    completed,
    track: toCloudTrack(track),
  })
}

export function watchNotInterested(uid: string, onChange: (items: NotInterested[]) => void, onError: (e: Error) => void): Unsubscribe {
  return onSnapshot(
    col(uid, 'notInterested'),
    (snapshot) => {
      onChange(
        snapshot.docs.flatMap((document) => {
          const data = document.data()
          if (typeof data.trackId !== 'string') return []
          return [
            {
              id: document.id,
              trackId: data.trackId,
              artist: typeof data.artist === 'string' ? data.artist : null,
              createdAt: typeof data.createdAt === 'number' ? data.createdAt : 0,
              section: typeof data.section === 'string' ? data.section : 'DISCOVERY',
            },
          ]
        }),
      )
    },
    onError,
  )
}

export async function markNotInterested(uid: string, track: Track, artist: string | null) {
  await setDoc(doc(col(uid, 'notInterested'), crypto.randomUUID()), {
    trackId: track.id,
    artist,
    createdAt: Date.now(),
    section: 'DISCOVERY',
  })
}

export async function undoNotInterested(uid: string, id: string) {
  const batch = writeBatch(requireDb())
  batch.set(doc(col(uid, 'deletions'), id), { entityType: TYPE_NOT_INTERESTED, deletedAt: Date.now() })
  batch.delete(doc(col(uid, 'notInterested'), id))
  await batch.commit()
}

/** Writes per batch: Firestore allows 500, and a feedback delete costs two (tombstone + delete). */
const BATCH_SIZE = 400

/**
 * Forgets what the recommendations learned. The listening log stays, because Wrapped counts it;
 * the marker below makes recommendations skip everything older on the web and on the phone.
 * Every "Not interested" verdict is removed, with tombstones for phone builds older than the marker.
 */
export async function resetTaste(uid: string): Promise<void> {
  const database = requireDb()
  await setDoc(doc(database, 'users', uid), { tasteResetAt: Date.now() }, { merge: true })
  const feedback = (await getDocs(col(uid, 'notInterested'))).docs
  for (let i = 0; i < feedback.length; i += BATCH_SIZE / 2) {
    const batch = writeBatch(database)
    const now = Date.now()
    for (const document of feedback.slice(i, i + BATCH_SIZE / 2)) {
      batch.set(doc(col(uid, 'deletions'), document.id), { entityType: TYPE_NOT_INTERESTED, deletedAt: now })
      batch.delete(document.ref)
    }
    await batch.commit()
  }
}

/** When the user last reset their recommendations, or 0. */
export function watchTasteReset(uid: string, onChange: (resetAt: number) => void, onError: (e: Error) => void): Unsubscribe {
  return onSnapshot(
    doc(requireDb(), 'users', uid),
    (snapshot) => {
      const value = snapshot.data()?.tasteResetAt
      onChange(typeof value === 'number' ? value : 0)
    },
    onError,
  )
}
