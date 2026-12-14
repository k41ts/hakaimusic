/**
 * Lyrics from LRCLIB (https://lrclib.net): open, key-less, and it allows calls from the browser.
 *
 * The web twin of the phone's DefaultLyricsRepository + LyricsMatcher, with the same rules, so
 * both apps show the same sheet for a song. A provider answers a text query with whatever is
 * closest, which is often a cover, a remix or a different song with the same name; the matcher
 * prefers showing nothing over showing the wrong lyrics.
 */
import { api } from './api.ts'
import { identify } from './identity.ts'
import type { Track } from './types.ts'

const CHANNEL_DECORATION = /\s*(?:-\s*topic|vevo|official(?:\s+(?:channel|music))?)$/i

export interface LyricsLine {
  /** Milliseconds from the start, or null for an unsynced sheet. */
  startMs: number | null
  text: string
}

export interface Lyrics {
  synced: boolean
  lines: LyricsLine[]
  /** Where the words came from, when it is not LRCLIB. */
  source?: string
}

export interface LyricsQuery {
  title: string
  artist: string | null
  durationMs: number | null
}

export interface LyricsCandidate {
  instrumental?: boolean
  title: string
  artist: string | null
  durationMs: number | null
  plain: string | null
  synced: string | null
}

const TIMESTAMP = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]/g
const METADATA = /^\[[a-zA-Z#]+:.*]$/
const OFFSET = /^\[offset:\s*([+-]?\d+)\s*]$/i

/** Timed lines in order. A malformed timestamp costs that one line, never the sheet. */
export function parseLrc(lrc: string): LyricsLine[] {
  const rows = lrc.split(/\r?\n/).map((row) => row.trim())
  const offsetRow = rows.map((row) => OFFSET.exec(row)).find(Boolean)
  const offset = offsetRow ? Number(offsetRow[1]) : 0
  const out: LyricsLine[] = []
  for (const row of rows) {
    if (!row || METADATA.test(row)) continue
    // Only the run of timestamps at the front counts; a bracketed `[x]` inside the words is text.
    const stamps: RegExpExecArray[] = []
    let end = 0
    for (const match of row.matchAll(TIMESTAMP)) {
      if (match.index !== end) break
      stamps.push(match as RegExpExecArray)
      end = match.index + match[0].length
    }
    const text = row.slice(end).trim()
    if (!stamps.length || !text) continue
    for (const [, min, sec, fraction = ''] of stamps) {
      // "34" is 340 ms, "3" is 300 ms: the field is a decimal fraction, so its width sets its scale.
      const fractionMs = fraction ? Number(fraction.slice(0, 3).padEnd(3, '0')) : 0
      out.push({ startMs: Math.max(0, Number(min) * 60_000 + Number(sec) * 1000 + fractionMs - offset), text })
    }
  }
  return out.sort((a, b) => (a.startMs ?? 0) - (b.startMs ?? 0))
}

export function parsePlain(text: string): LyricsLine[] {
  return text
    .split(/\r?\n/)
    .map((row) => row.trim())
    .filter(Boolean)
    .map((row) => ({ startMs: null, text: row }))
}

const CLOSE_DURATION_MS = 3_000
const WRONG_DURATION_MS = 10_000
const MIN_COVERAGE = 0.6
const ARTIST_SPLIT = /\s*(?:,|&|;|\/|\bfeat\.?|\bft\.?|\bwith\b|\bx\b)\s*/i
const TRAILING_QUALIFIER = /\s+[-–—]\s+.*$/
const BRACKETS = /[([【「『][^)\]】」』]*[)\]】」』]/g

function canonical(text: string): string {
  return text.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}]/gu, '')
}

function comparableTitle(text: string): string {
  return canonical(text.replace(BRACKETS, ' ').replace(/\s+feat\.?\s.*$/i, '').replace(TRAILING_QUALIFIER, ''))
}

function alike(a: string, b: string): boolean {
  const left = comparableTitle(a)
  return left !== '' && left === comparableTitle(b)
}

/** Any credit in common is enough: `Clean Bandit` and `Clean Bandit feat. Sean Paul` agree. */
function artistsOverlap(a: string | null, b: string | null): boolean {
  if (!a || !b) return false
  const names = a.split(ARTIST_SPLIT).map(canonical).filter(Boolean)
  const others = new Set(b.split(ARTIST_SPLIT).map(canonical).filter(Boolean))
  return names.some((name) => others.has(name))
}

function durationsAgree(q: LyricsQuery, c: LyricsCandidate): boolean {
  return q.durationMs != null && c.durationMs != null && Math.abs(q.durationMs - c.durationMs) <= CLOSE_DURATION_MS
}

/** Mostly transcribed shouting (`AAAAH`, `WOOOO`): matches on paper, tells the reader nothing. */
function isLowQuality(c: LyricsCandidate): boolean {
  const lines = (c.synced ?? c.plain ?? '')
    .split(/\r?\n/)
    .map((row) => row.replace(/\[[^\]]*]/g, '').trim())
    .filter(Boolean)
  if (!lines.length) return true
  const shouts = lines.filter((line) => !/\p{Ll}/u.test(line) && /(\p{L})\1{2,}/u.test(line.toLowerCase())).length
  return shouts >= 3 && shouts / lines.length >= 0.17
}

function plausible(q: LyricsQuery, c: LyricsCandidate): boolean {
  if (!c.synced?.trim() && !c.plain?.trim()) return false
  if (q.durationMs != null && c.durationMs != null && Math.abs(q.durationMs - c.durationMs) > WRONG_DURATION_MS) return false
  return !isLowQuality(c)
}

/**
 * Whether the sheet is for this song. A title alone is not enough: many songs share one, so the
 * artist or the length has to agree with it. The artist with a near-identical length is enough on
 * its own, for a provider that spells the title differently.
 */
function identifies(q: LyricsQuery, c: LyricsCandidate): boolean {
  const sameArtist = artistsOverlap(q.artist, c.artist)
  const sameLength = durationsAgree(q, c)
  return (alike(q.title, c.title) && (sameArtist || sameLength)) || (sameArtist && sameLength)
}

function score(q: LyricsQuery, c: LyricsCandidate): number {
  let total = 0
  if (alike(q.title, c.title)) total += 40
  if (artistsOverlap(q.artist, c.artist)) total += 30
  const synced = c.synced?.trim() ? parseLrc(c.synced) : []
  if (synced.length) {
    total += 200
    // A sheet that stops in the first part of the song is a stub, and reads as the song stopping.
    const last = synced[synced.length - 1].startMs ?? 0
    if (q.durationMs && last < q.durationMs * MIN_COVERAGE) total -= 500
  }
  if (durationsAgree(q, c)) total += 25
  return total
}

/** The sheet that belongs to the track, or null: most of the catalogue has no lyrics anywhere. */
export function bestLyrics(q: LyricsQuery, candidates: LyricsCandidate[]): Lyrics | null {
  // The provider lists this very title as an instrumental: the sheets under it are for a sung
  // original. A record titled "(Instrumental)" is only the artist's other version, and says
  // nothing about this one.
  if (candidates.some((c) => c.instrumental && !looksInstrumental(c.title, null) && identifies(q, c))) return null
  let best: { c: LyricsCandidate; s: number } | null = null
  for (const c of candidates) {
    if (c.instrumental || !plausible(q, c) || !identifies(q, c)) continue
    const s = score(q, c)
    if (s > 0 && (!best || s > best.s)) best = { c, s }
  }
  if (!best) return null
  const timed = best.c.synced?.trim() ? parseLrc(best.c.synced) : []
  if (timed.length) return { synced: true, lines: timed }
  const plain = best.c.plain ? parsePlain(best.c.plain) : []
  return plain.length ? { synced: false, lines: plain } : null
}

interface LrcLibRecord {
  trackName?: string
  artistName?: string
  duration?: number
  instrumental?: boolean
  plainLyrics?: string | null
  syncedLyrics?: string | null
}

const INSTRUMENTS =
  'piano|violin|cello|guitar|harp|orchestra|orchestral|strings|kalimba|ocarina|flute|saxophone|sax|music box|marimba|koto|erhu'
const PLAINLY_INSTRUMENTAL =
  /\b(instrumental|inst\.|karaoke|off[ -]?vocal|no vocals?|without vocals|backing track|minus ?one|orgel|8[ -]?bit|bgm|lo-?fi beats|sleep music|study music|relaxing music|meditation music)\b/i
const INSTRUMENT_VERSION = new RegExp(`\\b(${INSTRUMENTS})\\s+(cover|version|ver\\.?|solo|arrangement|arr\\.?|tutorial|instrumental|medley|collection|ost|theme)\\b`, 'i')
const INSTRUMENT_IN_BRACKETS = new RegExp(`[(\\[【「|｜]\\s*[^)\\]】」]*\\b(${INSTRUMENTS})\\b`, 'i')
const INSTRUMENT_WORD = new RegExp(`\\b(${INSTRUMENTS})\\b`, 'i')

/**
 * Whether a recording is plainly an instrumental, from its raw upload title and uploader: the
 * phone's rule. Read before cleaning, which strips exactly the brackets that say "(Piano Cover)".
 * "Piano" alone is not enough ("Piano Man" has words); it has to come with cover, version and the
 * like, sit inside brackets, or be in the uploader's name.
 */
export function looksInstrumental(rawTitle: string, uploader: string | null): boolean {
  return (
    PLAINLY_INSTRUMENTAL.test(rawTitle) ||
    INSTRUMENT_VERSION.test(rawTitle) ||
    INSTRUMENT_IN_BRACKETS.test(rawTitle) ||
    (uploader != null && INSTRUMENT_WORD.test(uploader))
  )
}

const cache = new Map<string, Promise<Lyrics | null>>()

/** Looks a track's lyrics up once per page load. */
export function lyricsFor(track: Track): Promise<Lyrics | null> {
  const hit = cache.get(track.id)
  if (hit) return hit
  if (looksInstrumental(track.title, track.artist)) return Promise.resolve(null)
  const identity = identify(track)
  // A title that names no artist is asked with its channel, minus " - Topic", "VEVO" and the like.
  const channel = track.artist?.replace(CHANNEL_DECORATION, '').trim() || null
  const query: LyricsQuery = { title: identity.cleanTitle, artist: identity.displayArtist ?? channel, durationMs: track.durationMs }
  const terms = [query.artist, query.title].filter(Boolean).join(' ')
  const request = fetch(`https://lrclib.net/api/search?q=${encodeURIComponent(terms)}`)
    .then((response) => (response.ok ? (response.json() as Promise<LrcLibRecord[]>) : []))
    .then((records) =>
      bestLyrics(
        query,
        records.flatMap((r) =>
          !r.trackName
            ? []
            : [{ instrumental: r.instrumental ?? false, title: r.trackName, artist: r.artistName ?? null, durationMs: r.duration ? r.duration * 1000 : null, plain: r.plainLyrics ?? null, synced: r.syncedLyrics ?? null }],
        ),
      ),
    )
    // No synced sheet agreed with the song: the words YouTube Music shows for this very video.
    .then(async (found) => found ?? (await fromYouTubeMusic(track.id)))
    .catch(() => {
      cache.delete(track.id) // a network failure is worth retrying; a miss is not
      return null
    })
  cache.set(track.id, request)
  return request
}

async function fromYouTubeMusic(videoId: string): Promise<Lyrics | null> {
  const { lyrics } = await api.lyrics(videoId)
  if (!lyrics) return null
  const lines = parsePlain(lyrics.text)
  return lines.length ? { synced: false, lines, source: lyrics.source ? `YouTube Music · ${lyrics.source}` : 'YouTube Music' } : null
}

/** The line being sung at `ms`, or -1 before the first. */
export function activeLine(lines: LyricsLine[], ms: number): number {
  let at = -1
  for (let i = 0; i < lines.length; i++) {
    if ((lines[i].startMs ?? Infinity) <= ms) at = i
    else break
  }
  return at
}
