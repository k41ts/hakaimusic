/**
 * Home-screen recommendations for the web app, from the same listening log the Android app syncs.
 *
 * Deliberately the same shape as the Android TasteProfileBuilder, smaller: every event is weighted
 * by how much of it was really heard, decayed by age with a 14-day half-life, and summed per artist
 * (or per uploader channel when the artist is unknown — a weaker key, so it counts for half).
 * "Not interested" verdicts suppress the track outright and push its artist down.
 */
import { identify } from './identity.ts'
import type { Track } from './types.ts'

export interface ListeningEvent {
  id: string
  trackId: string
  startedAt: number
  playDurationMs: number
  completed: boolean
  track: Track | null
}

export interface NotInterested {
  id: string
  trackId: string
  artist: string | null
  createdAt: number
  section: string
}

const DAY = 24 * 60 * 60 * 1000
const HALF_LIFE = 14 * DAY
const REJECT_HALF_LIFE = 30 * DAY
const decay = (age: number, halfLife: number) => Math.exp((-Math.LN2 * Math.max(0, age)) / halfLife)

/** 0..1 — a skip after 5 s is not a listen; a finished track is a full one. */
export function engagement(event: ListeningEvent): number {
  if (event.completed) return 1
  const duration = event.track?.durationMs
  const target = duration && duration > 0 ? duration * 0.6 : 90_000
  return Math.min(1, event.playDurationMs / target)
}

export function tasteKey(track: Track): { key: string; strength: number } | null {
  const artistKey = identify(track).artistKey
  if (artistKey) return { key: `a:${artistKey}`, strength: 1 }
  if (track.channelId) return { key: `c:${track.channelId}`, strength: 0.5 }
  return null
}

export interface TasteProfile {
  /** Affinity per artist/channel key, summing to 1. */
  affinity: Map<string, number>
  /** Tracks by weight, best seeds first, one per song. */
  seeds: Track[]
  /** Song keys heard in the last week: candidates already in rotation are not news. */
  recentSongs: Set<string>
  rejectedTracks: Set<string>
  rejectedKeys: Map<string, number>
}

export function buildProfile(events: ListeningEvent[], rejections: NotInterested[], now = Date.now()): TasteProfile {
  const affinity = new Map<string, number>()
  const trackWeight = new Map<string, { track: Track; weight: number }>()
  const recentSongs = new Set<string>()

  for (const event of events) {
    if (!event.track) continue
    const age = now - event.startedAt
    const weight = engagement(event) * decay(age, HALF_LIFE)
    if (weight <= 0) continue
    const taste = tasteKey(event.track)
    if (taste) affinity.set(taste.key, (affinity.get(taste.key) ?? 0) + weight * taste.strength)
    const song = identify(event.track).songKey
    const existing = trackWeight.get(song)
    trackWeight.set(song, { track: existing?.track ?? event.track, weight: (existing?.weight ?? 0) + weight })
    if (age < 7 * DAY) recentSongs.add(song)
  }

  const total = [...affinity.values()].reduce((a, b) => a + b, 0)
  if (total > 0) for (const [key, value] of affinity) affinity.set(key, value / total)

  const rejectedTracks = new Set<string>()
  const rejectedKeys = new Map<string, number>()
  for (const rejection of rejections) {
    rejectedTracks.add(rejection.trackId)
    if (rejection.artist) {
      const key = `a:${identify({ title: `${rejection.artist} - x`, artist: null }).artistKey}`
      const weight = decay(now - rejection.createdAt, REJECT_HALF_LIFE)
      rejectedKeys.set(key, Math.min(1, (rejectedKeys.get(key) ?? 0) + weight / 2))
    }
  }

  const seeds = [...trackWeight.values()]
    .sort((a, b) => b.weight - a.weight)
    .map((entry) => entry.track)
    .filter((track) => !rejectedTracks.has(track.id))
  return { affinity, seeds, recentSongs, rejectedTracks, rejectedKeys }
}

/**
 * Seeds for "because you listened to": the strongest tracks, but at most one per artist, so one
 * binge does not fill every shelf.
 */
export function pickSeeds(profile: TasteProfile, count: number): Track[] {
  const seenKeys = new Set<string>()
  const picked: Track[] = []
  for (const track of profile.seeds) {
    const key = tasteKey(track)?.key ?? track.id
    if (seenKeys.has(key)) continue
    seenKeys.add(key)
    picked.push(track)
    if (picked.length === count) break
  }
  return picked
}

export interface RankOptions {
  /** Ids that must not come back (already queued, the seed itself). */
  exclude?: Set<string>
  /** At most this many tracks per artist/channel. */
  perArtist?: number
  limit?: number
  /** Drop songs heard this week — right for discovery, wrong for "jump back in". */
  novelOnly?: boolean
}

/**
 * Orders candidates from YouTube's related list. Upstream order carries real signal, so it is the
 * base score; taste lifts known artists a little, rejections push down hard, and duplicates of one
 * song (lyric video, audio, MV) collapse to the first.
 */
export function rank(candidates: Track[], profile: TasteProfile, options: RankOptions = {}): Track[] {
  const { exclude = new Set(), perArtist = 2, limit = 20, novelOnly = true } = options
  const songs = new Set<string>()
  const scored: { track: Track; score: number; key: string }[] = []

  candidates.forEach((track, index) => {
    if (exclude.has(track.id) || profile.rejectedTracks.has(track.id)) return
    // Mixes and hour-long compilations are not songs.
    if (track.durationMs && (track.durationMs > 15 * 60 * 1000 || track.durationMs < 45 * 1000)) return
    const identity = identify(track)
    if (songs.has(identity.songKey)) return
    if (novelOnly && profile.recentSongs.has(identity.songKey)) return
    songs.add(identity.songKey)

    const taste = tasteKey(track)
    const key = taste?.key ?? `t:${track.id}`
    const base = 1 / (1 + index * 0.08)
    const affinity = taste ? (profile.affinity.get(taste.key) ?? 0) : 0
    const rejection = profile.rejectedKeys.get(key) ?? 0
    scored.push({ track, key, score: base * (1 + 0.6 * Math.sqrt(affinity)) * (1 - 0.9 * rejection) })
  })

  scored.sort((a, b) => b.score - a.score)
  const perKey = new Map<string, number>()
  const out: Track[] = []
  for (const entry of scored) {
    const used = perKey.get(entry.key) ?? 0
    if (used >= perArtist) continue
    perKey.set(entry.key, used + 1)
    out.push(entry.track)
    if (out.length === limit) break
  }
  return out
}

/** "Jump back in": recent distinct songs, newest first. */
export function recentlyPlayed(events: ListeningEvent[], limit = 12): Track[] {
  const songs = new Set<string>()
  const out: Track[] = []
  for (const event of [...events].sort((a, b) => b.startedAt - a.startedAt)) {
    if (!event.track || engagement(event) < 0.1) continue
    const key = identify(event.track).songKey
    if (songs.has(key)) continue
    songs.add(key)
    out.push(event.track)
    if (out.length === limit) break
  }
  return out
}
