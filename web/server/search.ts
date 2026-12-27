/**
 * The "All" search: YouTube Music's songs and the plain YouTube search's videos as one list.
 * The songs have the better art and artist; only the videos have uploads such as sped-up edits.
 */
import type { Track } from '../src/lib/types.ts'

/** How many matching songs lead the list before the videos get their turn. */
const LEADING_SONGS = 3

/** YouTube Music misses songs when the query keeps its brackets or quotes ("x (sped up)"). */
export function songsQuery(query: string): string {
  return query.replace(/[()[\]{}"“”]/g, ' ').replace(/\s+/g, ' ').trim() || query
}

/** Accents and case must not matter: "beyonce" finds "Beyoncé". */
function words(text: string): string[] {
  return text.normalize('NFKD').replace(/\p{M}/gu, '').toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean)
}

export function mergeTracks(query: string, songs: Track[], videos: Track[]): Track[] {
  const wanted = words(query)
  const matches = (song: Track) => {
    const have = words(`${song.title} ${song.artist ?? ''}`)
    return wanted.length > 0 && wanted.every((word) => have.some((h) => h.startsWith(word)))
  }
  const matching = songs.filter(matches)
  const rest = songs.filter((song) => !matching.includes(song))
  // A live stream has no length, and is not a song to play.
  const uploads = videos.filter((video) => video.durationMs !== null)

  const songById = new Map(songs.map((song) => [song.id, song]))
  const seen = new Set<string>()
  const out: Track[] = []
  /** Adds the next track of [queue] not already listed, so a duplicate does not cost a turn. */
  const take = (queue: Track[]) => {
    let track = queue.shift()
    while (track && seen.has(track.id)) track = queue.shift()
    if (!track) return
    seen.add(track.id)
    out.push(songById.get(track.id) ?? track)
  }

  for (let i = 0; i < LEADING_SONGS; i++) take(matching)
  while (uploads.length || matching.length) {
    take(uploads)
    take(matching)
  }
  while (rest.length) take(rest)
  return out
}
