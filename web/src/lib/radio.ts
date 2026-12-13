/**
 * Song radio: what plays after a song the user picked on its own (from search, say).
 *
 * The queue should follow the singer, not the search. A search for "gta 6 ost" that lands on one
 * song should continue with more by that artist, mixed with YouTube's related list, never with the
 * other results of the same search.
 */
import { identify } from './identity.ts'
import type { Track } from './types.ts'

const TOPIC = / - Topic$/
/** Videos about music rather than music: trailers, reactions, rankings. A radio plays songs. */
const NOT_A_SONG = /\b(trailer|teaser|gameplay|reaction|reacts?|evolution of|explained|review|interview|behind the scenes|tutorial|lesson|ranking|tier list|every .+ ranked)\b/i

export function isSong(track: Track): boolean {
  return !NOT_A_SONG.test(track.title)
}

function fold(value: string): string {
  return value.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}]/gu, '')
}

/** The name to search for to find more by this track's artist, or null when nothing names one. */
export function artistQuery(track: Track): string | null {
  const parsed = identify(track).displayArtist
  if (parsed) return parsed.split(/\s*[,&]\s*|\s+(?:x|×|feat\.?|ft\.?|with)\s+/i)[0].trim() || null
  return track.artist ? track.artist.replace(TOPIC, '').trim() || null : null
}

/** True when `candidate` is by the same artist as `seed`: same parsed artist, or same channel. */
export function sameArtist(seed: Track, candidate: Track): boolean {
  const name = artistQuery(seed)
  if (!name) return Boolean(seed.channelId && seed.channelId === candidate.channelId)
  const key = fold(name)
  const theirs = identify(candidate).artistKey
  if (theirs && fold(theirs) === key) return true
  // The uploader is the artist (an official or Topic channel) and the title names no one else.
  if (!theirs && candidate.artist && fold(candidate.artist.replace(TOPIC, '')) === key) return true
  return Boolean(!identify(seed).displayArtist && seed.channelId && seed.channelId === candidate.channelId)
}

/**
 * The song's name alone, with every bracket dropped: `Free Fallin'`, `Free Fallin' (2021 Mastered)`
 * and `Tom Petty & The Heartbreakers - Free Fallin'` are one song to a radio.
 */
export function looseTitle(track: Track): string {
  const name = identify(track).cleanTitle
    .replace(/[([【「『][^)\]】」』]*[)\]】」』]/g, ' ')
    // YouTube cuts long titles short with "...", which can leave a bracket open.
    .replace(/\s*[([【「『].*$/, '')
  return fold(name) || fold(track.title)
}

/** Two of the artist's own songs for each related one, artist first, skipping repeats. */
export function interleave(byArtist: Track[], related: Track[], limit: number): Track[] {
  const out: Track[] = []
  const seen = new Set<string>()
  const own = [...byArtist]
  const other = [...related]
  for (let turn = 0; out.length < limit && (own.length || other.length); turn++) {
    const track = (turn % 3 === 2 ? other.shift() ?? own.shift() : own.shift() ?? other.shift())!
    const key = looseTitle(track)
    if (seen.has(track.id) || seen.has(key)) continue
    seen.add(track.id)
    seen.add(key)
    out.push(track)
  }
  return out
}
