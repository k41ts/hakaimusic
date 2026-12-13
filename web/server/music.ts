/**
 * YouTube Music's own InnerTube identity (WEB_REMIX), for the two things it does better than the
 * plain YouTube search: finding songs, and what to play after one.
 *
 * Its song search returns tracks with the real artist and album split out and square album art,
 * where the YouTube search returns uploads (lyric videos, trailers, compilations) titled however
 * the uploader liked. Its radio (`RDAMVM<id>`) is the "start radio" mix YouTube Music builds from
 * one song, which leans on that song's artist. Neither needs an API key.
 */
import type { Track } from '../src/lib/types.ts'

const BASE_URL = 'https://music.youtube.com/youtubei/v1'
const ORIGIN = 'https://music.youtube.com'
const CLIENT_VERSION = '1.20251201.01.00'
const USER_AGENT =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'
/** The "Songs" filter of YouTube Music search. */
export const MUSIC_SONGS_PARAMS = 'EgWKAQIIAWoKEAkQBRAKEAMQBA=='

type Obj = Record<string, unknown>
const isObj = (value: unknown): value is Obj => typeof value === 'object' && value !== null && !Array.isArray(value)

export class MusicError extends Error {}

export async function music(endpoint: 'search' | 'next', body: Obj): Promise<Obj> {
  const response = await fetch(`${BASE_URL}/${endpoint}?prettyPrint=false`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'User-Agent': USER_AGENT,
      Origin: ORIGIN,
      Referer: `${ORIGIN}/`,
      'X-Youtube-Client-Name': '67',
      'X-Youtube-Client-Version': CLIENT_VERSION,
    },
    body: JSON.stringify({ context: { client: { clientName: 'WEB_REMIX', clientVersion: CLIENT_VERSION, hl: 'en', gl: 'ID' } }, ...body }),
    signal: AbortSignal.timeout(10_000),
  })
  if (!response.ok) throw new MusicError(`music ${endpoint} HTTP ${response.status}`)
  return (await response.json()) as Obj
}

type Run = { text?: string; navigationEndpoint?: Obj }

function runsOf(node: unknown): Run[] {
  return isObj(node) && Array.isArray(node.runs) ? (node.runs.filter(isObj) as Run[]) : []
}

function pageType(run: Run): string | null {
  const browse = run.navigationEndpoint?.browseEndpoint
  if (!isObj(browse)) return null
  const configs = browse.browseEndpointContextSupportedConfigs
  const config = isObj(configs) ? configs.browseEndpointContextMusicConfig : null
  return isObj(config) && typeof config.pageType === 'string' ? config.pageType : null
}

function browseId(run: Run): string | null {
  const browse = run.navigationEndpoint?.browseEndpoint
  return isObj(browse) && typeof browse.browseId === 'string' ? browse.browseId : null
}

const DURATION = /^\d{1,2}(:\d{2}){1,2}$/

function durationMs(label: string | undefined): number | null {
  if (!label || !DURATION.test(label)) return null
  return label.split(':').reduce((total, part) => total * 60 + Number(part), 0) * 1000
}

/** Album art comes sized for a 60px row; ask Google's image server for 544px instead. */
export function squareArt(url: string): string {
  return url.replace(/=w\d+-h\d+[^/]*$/, '=w544-h544-l90-rj')
}

function lastThumb(node: unknown): string | null {
  let found: string | null = null
  const visit = (value: unknown, depth: number) => {
    if (found || depth > 8 || !isObj(value)) return
    if (Array.isArray(value.thumbnails)) {
      const last = value.thumbnails.filter(isObj).at(-1)
      if (last && typeof last.url === 'string') found = last.url
      return
    }
    for (const child of Object.values(value)) visit(child, depth + 1)
  }
  visit(node, 0)
  return found ? squareArt(found) : null
}

/**
 * Artists are the byline runs that link to an artist page. Uploads with no artist page credit the
 * byline's first segment (the text before the first " • ").
 */
function credits(byline: Run[]): { artist: string | null; channelId: string | null } {
  const artists = byline.filter((run) => pageType(run) === 'MUSIC_PAGE_TYPE_ARTIST' || pageType(run) === 'MUSIC_PAGE_TYPE_USER_CHANNEL')
  if (artists.length) {
    return { artist: artists.map((run) => run.text ?? '').filter(Boolean).join(', '), channelId: browseId(artists[0]) }
  }
  const first = byline.findIndex((run) => run.text?.trim() === '•')
  const head = (first === -1 ? byline : byline.slice(0, first)).map((run) => run.text ?? '').join('').trim()
  return { artist: head && !DURATION.test(head) ? head : null, channelId: null }
}

function listItem(renderer: Obj): Track | null {
  const columns = Array.isArray(renderer.flexColumns) ? renderer.flexColumns.filter(isObj) : []
  const column = (i: number) => {
    const inner = columns[i]?.musicResponsiveListItemFlexColumnRenderer
    return isObj(inner) ? runsOf(inner.text) : []
  }
  const data = renderer.playlistItemData
  const id = isObj(data) && typeof data.videoId === 'string' ? data.videoId : null
  const title = column(0).map((run) => run.text ?? '').join('').trim()
  if (!id || !title) return null
  const byline = column(1)
  // A song's byline reads "Artist • Album • 3:33"; a row of a different kind starts "Video • ".
  const label = byline[0]?.text?.trim()
  if (label === 'Video' || label === 'Episode' || label === 'Podcast') return null
  const duration = [...byline].reverse().find((run) => DURATION.test(run.text?.trim() ?? ''))?.text?.trim()
  return { id, title, ...credits(byline), thumbnailUrl: lastThumb(renderer.thumbnail), durationMs: durationMs(duration) }
}

function panelItem(renderer: Obj): Track | null {
  const id = typeof renderer.videoId === 'string' ? renderer.videoId : null
  const title = runsOf(renderer.title).map((run) => run.text ?? '').join('').trim()
  if (!id || !title) return null
  const length = runsOf(renderer.lengthText)[0]?.text?.trim()
  return { id, title, ...credits(runsOf(renderer.longBylineText)), thumbnailUrl: lastThumb(renderer.thumbnail), durationMs: durationMs(length) }
}

/** Every song row in a YouTube Music response: search rows and radio panel rows alike. */
export function parseMusicTracks(root: Obj): Track[] {
  const out: Track[] = []
  const seen = new Set<string>()
  const visit = (node: unknown, depth: number) => {
    if (depth > 40 || node === null || typeof node !== 'object') return
    if (Array.isArray(node)) {
      for (const child of node) visit(child, depth + 1)
      return
    }
    for (const [key, value] of Object.entries(node as Obj)) {
      if (!isObj(value)) {
        if (Array.isArray(value)) visit(value, depth + 1)
        continue
      }
      const track =
        key === 'musicResponsiveListItemRenderer' ? listItem(value) : key === 'playlistPanelVideoRenderer' ? panelItem(value) : null
      if (track) {
        if (!seen.has(track.id)) {
          seen.add(track.id)
          out.push(track)
        }
        continue
      }
      visit(value, depth + 1)
    }
  }
  visit(root, 0)
  return out
}
