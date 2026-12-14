/**
 * Wrapped: what someone actually listened to over a day, a week, a month or a year.
 *
 * Pure counting over the listening log, the same rules as the Android app's `Wrapped.kt`, so both
 * show the same numbers for the same history. A start shorter than [MIN_PLAY_MS] is a skip, not a
 * play: it adds its seconds to the minutes but never makes a song or an artist "top".
 */
import { artistChannel, displayArtist, identify } from './identity.ts'
import type { Track } from './types.ts'

export type Period = 'day' | 'week' | 'month' | 'year'

export interface WrappedEvent {
  startedAt: number
  playDurationMs: number
  track: Track | null
}

export interface TopSong {
  track: Track
  plays: number
  minutes: number
}

export interface TopArtist {
  /** Unique within one Wrapped: their channel, or their name. */
  key: string
  name: string
  plays: number
  minutes: number
  /** Their most played song in the range, for a picture. */
  track: Track
}

export interface Wrapped {
  period: Period
  start: number
  end: number
  minutes: number
  plays: number
  songs: number
  artists: number
  topSongs: TopSong[]
  topArtists: TopArtist[]
  /** Hour of day (0–23) with the most listening, or null with nothing played. */
  peakHour: number | null
  /** Minutes per hour of day, 24 entries. */
  byHour: number[]
  /** The calendar day with the most minutes (its midnight), for ranges longer than a day. */
  biggestDay: { day: number; minutes: number } | null
  /** Most days in a row with any listening, inside the range. */
  streak: number
  /** Artists first heard in this range, as far back as the log goes; null with no earlier history. */
  newArtists: string[] | null
  /** Minutes in the range before this one, to compare against; null when there is no history. */
  previousMinutes: number | null
}

export const MIN_PLAY_MS = 30_000
const MINUTE = 60_000
const DAY = 86_400_000

/** The range [start, end) of a period, `offset` periods back from the one containing `now`. */
export function rangeOf(period: Period, now: number, offset = 0): { start: number; end: number } {
  const at = new Date(now)
  let start: Date
  let end: Date
  if (period === 'day') {
    start = new Date(at.getFullYear(), at.getMonth(), at.getDate() + offset)
    end = new Date(start.getFullYear(), start.getMonth(), start.getDate() + 1)
  } else if (period === 'week') {
    // Weeks start on Monday.
    const sinceMonday = (at.getDay() + 6) % 7
    start = new Date(at.getFullYear(), at.getMonth(), at.getDate() - sinceMonday + offset * 7)
    end = new Date(start.getFullYear(), start.getMonth(), start.getDate() + 7)
  } else if (period === 'month') {
    start = new Date(at.getFullYear(), at.getMonth() + offset, 1)
    end = new Date(start.getFullYear(), start.getMonth() + 1, 1)
  } else {
    start = new Date(at.getFullYear() + offset, 0, 1)
    end = new Date(start.getFullYear() + 1, 0, 1)
  }
  return { start: start.getTime(), end: end.getTime() }
}

/** The artist a play counts toward: the first credit, so "Tulus" and "Tulus, Sal Priadi" add up. */
export function artistOf(track: Track): string {
  const name = displayArtist(track)
  return name.split(/\s*[,&]\s*|\s+(?:x|×|feat\.?|ft\.?|with)\s+/i)[0].trim() || name
}

const artistKey = (name: string) => name.toLowerCase().normalize('NFKC')
/**
 * An artist is their own channel when the song comes from it, else their name. The channel of a
 * lyrics or label upload belongs to many artists, so it never counts as one of them.
 */
const artistKeyOf = (track: Track, name: string) => {
  const channel = artistChannel(track, name)
  return channel ? `id:${channel}` : artistKey(name)
}
const dayOf = (time: number) => {
  const d = new Date(time)
  return new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime()
}

/**
 * @param events the whole log available, newest or oldest first; anything outside the range is
 *   used only for "new artists" and the comparison with the previous range.
 */
export function wrap(events: WrappedEvent[], period: Period, now: number, offset = 0): Wrapped {
  const { start, end } = rangeOf(period, now, offset)
  const previous = rangeOf(period, now, offset - 1)
  const inRange = events.filter((e) => e.track && e.startedAt >= start && e.startedAt < end)

  const songs = new Map<string, TopSong>()
  const artists = new Map<string, { name: string; names: Map<string, number>; plays: number; minutes: number; songs: Map<string, TopSong> }>()
  const byHour = new Array<number>(24).fill(0)
  const byDay = new Map<number, number>()
  let totalMs = 0
  let plays = 0

  for (const event of inRange) {
    const track = event.track!
    const minutes = event.playDurationMs / MINUTE
    const counted = event.playDurationMs >= MIN_PLAY_MS ? 1 : 0
    totalMs += event.playDurationMs
    plays += counted
    byHour[new Date(event.startedAt).getHours()] += minutes
    const day = dayOf(event.startedAt)
    byDay.set(day, (byDay.get(day) ?? 0) + minutes)

    // The same song uploaded twice is one song.
    const songKey = identify(track).songKey
    const song = songs.get(songKey) ?? { track, plays: 0, minutes: 0 }
    song.plays += counted
    song.minutes += minutes
    songs.set(songKey, song)

    const name = artistOf(track)
    const key = artistKeyOf(track, name)
    const artist = artists.get(key) ?? { name, names: new Map<string, number>(), plays: 0, minutes: 0, songs: new Map() }
    artist.names.set(name, (artist.names.get(name) ?? 0) + 1)
    // One artist page can be credited as "Tulus" and as "Muhammad Tulus"; the commoner wins.
    artist.name = [...artist.names.entries()].sort((a, b) => b[1] - a[1])[0][0]
    artist.plays += counted
    artist.minutes += minutes
    artist.songs.set(songKey, song)
    artists.set(key, artist)
  }

  // One artist reached through several channels, or through their own channel and someone else's
  // upload, is one artist: entries sharing a credited name are joined, into a channel one first.
  const loose = (name: string) => artistKey(name).replace(/[^\p{L}\p{N}]+/gu, '')
  const ordered = [...artists].sort(([a], [b]) => Number(b.startsWith('id:')) - Number(a.startsWith('id:')))
  artists.clear()
  for (const [key, entry] of ordered) {
    const home = [...artists.values()].find((kept) => [...kept.names.keys()].some((n) => [...entry.names.keys()].some((m) => loose(n) === loose(m))))
    if (!home) {
      artists.set(key, entry)
      continue
    }
    home.plays += entry.plays
    home.minutes += entry.minutes
    for (const [n, count] of entry.names) home.names.set(n, (home.names.get(n) ?? 0) + count)
    for (const [k, song] of entry.songs) home.songs.set(k, song)
    home.name = [...home.names.entries()].sort((a, b) => b[1] - a[1])[0][0]
  }

  const byPlays = <T extends { plays: number; minutes: number }>(a: T, b: T) => b.plays - a.plays || b.minutes - a.minutes
  const topSongs = [...songs.values()].filter((s) => s.plays > 0).sort(byPlays).slice(0, 5)
  const topArtists = [...artists.entries()]
    .filter(([, a]) => a.plays > 0)
    .sort(([, a], [, b]) => b.minutes - a.minutes || b.plays - a.plays)
    .slice(0, 5)
    .map(([key, { name, plays, minutes, songs }]) => ({ key, name, plays, minutes, track: [...songs.values()].sort(byPlays)[0].track }))

  const peak = byHour.reduce((best, minutes, hour) => (minutes > byHour[best] ? hour : best), 0)
  const biggest = [...byDay.entries()].sort((a, b) => b[1] - a[1])[0]

  let streak = 0
  let run = 0
  for (let day = dayOf(start); day < end; day = dayOf(day + DAY + 3_600_000)) {
    run = byDay.has(day) ? run + 1 : 0
    streak = Math.max(streak, run)
  }

  const earlier = events.filter((e) => e.track && e.startedAt < start).map((e) => e.track!)
  const heardBefore = new Set(earlier.map((track) => artistKeyOf(track, artistOf(track))))
  const heardNames = new Set(earlier.map((track) => loose(artistOf(track))))
  const hasEarlier = events.some((e) => e.startedAt < start)
  const newArtists = hasEarlier
    ? [...artists.entries()].filter(([key, a]) => !heardBefore.has(key) && ![...a.names.keys()].some((n) => heardNames.has(loose(n))) && a.plays > 0).map(([, a]) => a.name)
    : null

  const before = events.filter((e) => e.startedAt >= previous.start && e.startedAt < previous.end)
  const previousMinutes = hasEarlier ? before.reduce((sum, e) => sum + e.playDurationMs, 0) / MINUTE : null

  return {
    period,
    start,
    end,
    minutes: totalMs / MINUTE,
    plays,
    songs: [...songs.values()].filter((s) => s.plays > 0).length,
    artists: [...artists.values()].filter((a) => a.plays > 0).length,
    topSongs,
    topArtists,
    peakHour: totalMs > 0 ? peak : null,
    byHour,
    biggestDay: period !== 'day' && biggest ? { day: biggest[0], minutes: biggest[1] } : null,
    streak: period === 'day' ? (inRange.length ? 1 : 0) : streak,
    newArtists,
    previousMinutes,
  }
}

/** A name for when someone listens most. */
export function listenerKind(hour: number): string {
  if (hour < 5) return 'Night owl'
  if (hour < 11) return 'Early riser'
  if (hour < 17) return 'Daytime listener'
  if (hour < 21) return 'Evening listener'
  return 'Late-night listener'
}
