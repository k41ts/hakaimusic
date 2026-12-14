/**
 * YouTube Music's own InnerTube identity (WEB_REMIX), for the two things it does better than the
 * plain YouTube search: finding songs, and what to play after one.
 *
 * Its song search returns tracks with the real artist and album split out and square album art,
 * where the YouTube search returns uploads (lyric videos, trailers, compilations) titled however
 * the uploader liked. Its radio (`RDAMVM<id>`) is the "start radio" mix YouTube Music builds from
 * one song, which leans on that song's artist. Neither needs an API key.
 */
import type { ChannelSummary, Track } from '../src/lib/types.ts'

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

export async function music(endpoint: 'search' | 'next' | 'browse', body: Obj): Promise<Obj> {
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
  // Search rows end their byline with the length; playlist and album rows keep it in a column
  // of its own on the right.
  const fixed = Array.isArray(renderer.fixedColumns) ? renderer.fixedColumns.filter(isObj) : []
  const fixedRuns = fixed.flatMap((col) => (isObj(col.musicResponsiveListItemFixedColumnRenderer) ? runsOf(col.musicResponsiveListItemFixedColumnRenderer.text) : []))
  const duration = [...byline, ...fixedRuns].reverse().find((run) => DURATION.test(run.text?.trim() ?? ''))?.text?.trim()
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

/** YouTube Music's search, artists only. */
const MUSIC_ARTISTS_PARAMS = 'EgWKAQIgAWoKEAkQBRAKEAMQBA=='
const PHOTO_SIZE = 800

const looseName = (name: string) => name.toLowerCase().normalize('NFKC').replace(/\s*-\s*topic$/, '').replace(/[^\p{L}\p{N}]+/gu, '')

/** Every thumbnail url under a node, in document order. */
function thumbnailUrls(node: unknown, found: string[] = []): string[] {
  if (Array.isArray(node)) node.forEach((child) => thumbnailUrls(child, found))
  else if (isObj(node)) {
    for (const [key, value] of Object.entries(node)) {
      if (key === 'thumbnails' && Array.isArray(value)) {
        const last = value[value.length - 1]
        if (isObj(last) && typeof last.url === 'string') found.push(last.url)
      } else thumbnailUrls(value, found)
    }
  }
  return found
}

/**
 * The photo on an artist's YouTube Music page, the one the YouTube Music app shows: a wide banner
 * that Google crops to a square around the face when asked for one (`-p`), or the square portrait
 * of a page without a banner. Null for a channel that is not an artist page.
 */
async function artistPagePhoto(id: string): Promise<{ name: string | null; photoUrl: string | null }> {
  const raw = await music('browse', { browseId: id })
  const header = isObj(raw.header) ? raw.header : null
  if (!header) return { name: null, photoUrl: null }
  const renderer = Object.values(header).find(isObj)
  const name = renderer ? runsOf(renderer.title).map((run) => run.text ?? '').join('') || null : null
  const url = thumbnailUrls(header).find((u) => /^https:\/\/(yt3|lh3)\.googleusercontent\.com\//.test(u))
  if (!url) return { name, photoUrl: null }
  return { name, photoUrl: `${url.replace(/=[^/=]*$/, '')}=w${PHOTO_SIZE}-h${PHOTO_SIZE}-p-l90-rj` }
}

/** The artist page whose name is this name, from YouTube Music's artist search. */
async function findArtistPage(name: string): Promise<string | null> {
  const raw = await music('search', { query: name, params: MUSIC_ARTISTS_PARAMS })
  const wanted = looseName(name)
  let match: string | null = null
  const visit = (node: unknown) => {
    if (match) return
    if (Array.isArray(node)) return node.forEach(visit)
    if (!isObj(node)) return
    const item = node.musicResponsiveListItemRenderer
    if (isObj(item)) {
      const columns = Array.isArray(item.flexColumns) ? item.flexColumns : []
      const first = columns[0]
      const title = isObj(first) && isObj(first.musicResponsiveListItemFlexColumnRenderer) ? runsOf(first.musicResponsiveListItemFlexColumnRenderer.text).map((r) => r.text ?? '').join('') : ''
      const id = isObj(item.navigationEndpoint) && isObj(item.navigationEndpoint.browseEndpoint) ? item.navigationEndpoint.browseEndpoint.browseId : null
      if (typeof id === 'string' && /^UC[\w-]{22}$/.test(id) && looseName(title) === wanted) match = id
      return
    }
    Object.values(node).forEach(visit)
  }
  visit(raw)
  return match
}

/** An artist's photo by artist page id, or by name when the song carried no artist page. */
export async function artistPhoto(id: string | null, name: string | null): Promise<{ id: string | null; photoUrl: string | null }> {
  if (id) {
    const page = await artistPagePhoto(id).catch(() => null)
    if (page?.photoUrl) return { id, photoUrl: page.photoUrl }
  }
  if (!name) return { id, photoUrl: null }
  const found = await findArtistPage(name)
  if (!found) return { id: null, photoUrl: null }
  const page = await artistPagePhoto(found)
  return { id: found, photoUrl: page.photoUrl }
}

/** The browseId of the artist page's "Top songs" shelf link: a playlist of all their songs. */
function songsPlaylist(node: unknown): string | null {
  if (Array.isArray(node)) {
    for (const item of node) {
      const found = songsPlaylist(item)
      if (found) return found
    }
    return null
  }
  if (!isObj(node)) return null
  const shelf = node.musicShelfRenderer
  if (isObj(shelf)) {
    const endpoint = (shelf.bottomEndpoint as Obj | undefined)?.browseEndpoint as Obj | undefined
    const id = endpoint?.browseId
    if (typeof id === 'string' && id.startsWith('VL')) return id
  }
  for (const value of Object.values(node)) {
    const found = songsPlaylist(value)
    if (found) return found
  }
  return null
}

/**
 * An artist's songs from their YouTube Music page. Topic channels have no Videos tab, so this is
 * where their music is: the whole songs list when the page links one, else the top songs it shows.
 */
export async function artistSongs(id: string): Promise<Track[]> {
  const page = await music('browse', { browseId: id })
  const playlist = songsPlaylist(page)
  if (playlist) {
    const songs = parseMusicTracks(await music('browse', { browseId: playlist }))
    if (songs.length) return songs
  }
  return parseMusicTracks(page)
}

/**
 * Artists whose name is what was searched for, or part of it ("tulus", "tulus teh hijau"), from
 * YouTube Music's artist search: what Spotify puts at the top of its results. A search for a
 * song or a soundtrack names no artist, and gets none, rather than whoever YouTube offers; nor
 * does a page named like a song that nobody listens to.
 */
export async function searchArtists(query: string, max = 3): Promise<ChannelSummary[]> {
  const raw = await music('search', { query, params: MUSIC_ARTISTS_PARAMS })
  const wanted = looseName(query)
  const found: ChannelSummary[] = []
  const visit = (node: unknown) => {
    if (found.length >= max) return
    if (Array.isArray(node)) return node.forEach(visit)
    if (!isObj(node)) return
    const item = node.musicResponsiveListItemRenderer
    if (!isObj(item)) return Object.values(node).forEach(visit)
    const columns = Array.isArray(item.flexColumns) ? item.flexColumns.filter(isObj) : []
    const column = (i: number) => {
      const inner = columns[i]?.musicResponsiveListItemFlexColumnRenderer
      return isObj(inner) ? runsOf(inner.text).map((r) => r.text ?? '').join('').trim() : ''
    }
    const endpoint = isObj(item.navigationEndpoint) ? item.navigationEndpoint.browseEndpoint : null
    const id = isObj(endpoint) ? endpoint.browseId : null
    const name = column(0)
    const key = looseName(name)
    if (typeof id !== 'string' || !/^UC[\w-]{22}$/.test(id) || !key || !(wanted.includes(key) || key.includes(wanted))) return
    // A real artist has listeners; a page that only shares a song's name has a few subscribers.
    if (!/monthly/i.test(column(1))) return
    const photo = lastThumb(item.thumbnail)
    found.push({
      id,
      name,
      avatarUrl: photo && /^https:\/\/(yt3|lh3)\.googleusercontent\.com\//.test(photo) ? `${photo.replace(/=[^/=]*$/, '')}=w320-h320-p-l90-rj` : photo,
      // "Artist • 2.4M subscribers": the kind is said by the card already.
      subtitle: column(1).replace(/^Artist\s*•\s*/, '') || null,
      isArtist: true,
    })
  }
  visit(raw)
  return found
}

/** The first string under [key] anywhere below [node] that [accept] takes. */
function findString(node: unknown, key: string, accept: (value: string) => boolean): string | null {
  if (Array.isArray(node)) {
    for (const child of node) {
      const found = findString(child, key, accept)
      if (found) return found
    }
    return null
  }
  if (!isObj(node)) return null
  const own = node[key]
  if (typeof own === 'string' && accept(own)) return own
  for (const value of Object.values(node)) {
    const found = findString(value, key, accept)
    if (found) return found
  }
  return null
}

function findObject(node: unknown, key: string): Obj | null {
  if (Array.isArray(node)) {
    for (const child of node) {
      const found = findObject(child, key)
      if (found) return found
    }
    return null
  }
  if (!isObj(node)) return null
  if (isObj(node[key])) return node[key] as Obj
  for (const value of Object.values(node)) {
    const found = findObject(value, key)
    if (found) return found
  }
  return null
}

/**
 * The words YouTube Music shows on its Lyrics tab for this video, and their source ("LyricFind").
 * They belong to the video, so nothing has to be matched; they are not timed. Null when the video
 * has no Lyrics tab.
 */
export async function videoLyrics(videoId: string): Promise<{ text: string; source: string | null } | null> {
  const next = await music('next', { videoId })
  const browseId = findString(next, 'browseId', (id) => id.startsWith('MPLY'))
  if (!browseId) return null
  const shelf = findObject(await music('browse', { browseId }), 'musicDescriptionShelfRenderer')
  const text = runsOf(shelf?.description).map((run) => run.text ?? '').join('').replace(/\r/g, '').trim()
  if (!text) return null
  const footer = runsOf(shelf?.footer).map((run) => run.text ?? '').join('').replace(/^Source:\s*/, '').trim()
  return { text, source: footer || null }
}
