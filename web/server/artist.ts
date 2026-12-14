/**
 * An artist's page, read from their YouTube Music page: what Spotify shows on one.
 *
 * YouTube Music lays an artist page out as a header and a list of shelves: Top songs, Albums,
 * Singles & EPs, Videos, Featured on, Playlists by…, Fans might also like, and About. Every one of
 * them is read here and none is required, because which shelves a page has depends on the artist.
 * A page with none of the music shelves is a plain channel (a vlogger, a label, a lyrics channel)
 * and is not an artist, whatever header it has.
 */
import { music, parseMusicTracks, squareArt } from './music.ts'
import type { ArtistPage, ArtistRelease, ArtistSummary, PlaylistSummary, PopularTrack, Track } from '../src/lib/types.ts'

type Obj = Record<string, unknown>
const isObj = (value: unknown): value is Obj => typeof value === 'object' && value !== null && !Array.isArray(value)
const get = (node: unknown, ...path: (string | number)[]): unknown =>
  path.reduce<unknown>((at, key) => (isObj(at) || Array.isArray(at) ? (at as Record<string | number, unknown>)[key] : undefined), node)

export function text(node: unknown): string | null {
  const runs = get(node, 'runs')
  if (!Array.isArray(runs)) return null
  const joined = runs.map((run) => (isObj(run) && typeof run.text === 'string' ? run.text : '')).join('').trim()
  return joined || null
}

export function lastThumbnail(node: unknown, depth = 0): string | null {
  if (depth > 8 || !(isObj(node) || Array.isArray(node))) return null
  if (isObj(node) && Array.isArray(node.thumbnails)) {
    const last = node.thumbnails.filter(isObj).at(-1)
    return last && typeof last.url === 'string' ? last.url : null
  }
  for (const child of Object.values(node)) {
    const found = lastThumbnail(child, depth + 1)
    if (found) return found
  }
  return null
}

/** Every value under [key] anywhere below [node], in document order. */
function findAll(node: unknown, key: string, found: unknown[] = []): unknown[] {
  if (Array.isArray(node)) node.forEach((child) => findAll(child, key, found))
  else if (isObj(node)) {
    for (const [k, value] of Object.entries(node)) {
      if (k === key) found.push(value)
      else findAll(value, key, found)
    }
  }
  return found
}

const YEAR = /\b(19|20)\d{2}\b/
const PERSON_PHOTO = /^https:\/\/(yt3|lh3)\.googleusercontent\.com\//

/** Google's image server crops around the face when asked for a square with `-p`. */
function sized(url: string, width: number, height: number): string {
  return `${url.replace(/=[^/=]*$/, '')}=w${width}-h${height}-p-l90-rj`
}

export function release(item: Obj, shelfKind: string): ArtistRelease | null {
  const title = text(item.title)
  const playlistId = findAll(item.thumbnailOverlay, 'playlistId').find((v): v is string => typeof v === 'string')
  if (!title || !playlistId) return null
  const subtitle = text(item.subtitle) ?? ''
  // "Single • 2026", "EP • 2020", or just "2022" on the Albums shelf.
  const parts = subtitle.split('•').map((part) => part.trim())
  const kind = parts.length > 1 && !YEAR.test(parts[0]) ? parts[0] : shelfKind
  const thumb = lastThumbnail(item.thumbnailRenderer)
  return { playlistId, title, kind, year: subtitle.match(YEAR)?.[0] ?? null, thumbnailUrl: thumb ? squareArt(thumb) : null }
}

export function playlist(item: Obj): PlaylistSummary | null {
  const title = text(item.title)
  const browseId = get(item, 'navigationEndpoint', 'browseEndpoint', 'browseId')
  if (!title || typeof browseId !== 'string' || !browseId.startsWith('VL')) return null
  const thumb = lastThumbnail(item.thumbnailRenderer)
  return {
    id: browseId.slice(2),
    title,
    // "Playlist • YouTube Music" says nothing the shelf title has not; keep who made it.
    author: (text(item.subtitle) ?? '').replace(/^Playlist\s*•\s*/, '') || null,
    thumbnailUrl: thumb ? squareArt(thumb) : null,
    trackCount: null,
  }
}

export function relatedArtist(item: Obj): ArtistSummary | null {
  const name = text(item.title)
  const id = get(item, 'navigationEndpoint', 'browseEndpoint', 'browseId')
  if (!name || typeof id !== 'string' || !/^UC[\w-]{22}$/.test(id)) return null
  const thumb = lastThumbnail(item.thumbnailRenderer)
  return { id, name, photoUrl: thumb && PERSON_PHOTO.test(thumb) ? sized(thumb, 320, 320) : thumb, audience: text(item.subtitle) }
}

export function video(item: Obj, artist: { id: string; name: string }): Track | null {
  const title = text(item.title)
  const id = get(item, 'navigationEndpoint', 'watchEndpoint', 'videoId')
  if (!title || typeof id !== 'string') return null
  return { id, title, artist: artist.name, channelId: artist.id, thumbnailUrl: lastThumbnail(item.thumbnailRenderer), durationMs: null }
}

/** "274M plays" from a Top songs row, which has it where a search row has the album. */
function playsOf(row: Obj): string | null {
  for (const column of Array.isArray(row.flexColumns) ? row.flexColumns : []) {
    const value = text(get(column, 'musicResponsiveListItemFlexColumnRenderer', 'text'))
    if (value && /\bplays?$/i.test(value)) return value
  }
  return null
}

/**
 * Reads a YouTube Music artist page. Null when the page is not an artist's. The caller fills in
 * [ArtistPage.songs] and the popular songs' lengths from the songs playlist, which the Top songs
 * rows lack.
 */
export function parseArtistPage(id: string, raw: Obj): (ArtistPage & { songsPlaylistId: string | null }) | null {
  const header = get(raw, 'header', 'musicImmersiveHeaderRenderer') ?? get(raw, 'header', 'musicVisualHeaderRenderer')
  if (!isObj(header)) return null
  const name = text(header.title)
  if (!name) return null
  const artist = { id, name }

  const sections = get(raw, 'contents', 'singleColumnBrowseResultsRenderer', 'tabs', 0, 'tabRenderer', 'content', 'sectionListRenderer', 'contents')
  const page: ArtistPage & { songsPlaylistId: string | null } = {
    id,
    name,
    photoUrl: null,
    bannerUrl: null,
    monthlyListeners: text(header.monthlyListenerCount)?.replace(/\s*monthly audience$/i, '') ?? null,
    subscribers: text(get(header, 'subscriptionButton', 'subscribeButtonRenderer', 'subscriberCountText')),
    about: null,
    views: null,
    popular: [],
    songs: [],
    albums: [],
    singles: [],
    videos: [],
    featuredOn: [],
    playlists: [],
    related: [],
    songsPlaylistId: null,
  }

  // An immersive header carries a wide banner; a visual one a square portrait.
  const photo = lastThumbnail(header.thumbnail) ?? lastThumbnail(header.foregroundThumbnail)
  if (photo && PERSON_PHOTO.test(photo)) {
    page.photoUrl = sized(photo, 800, 800)
    if (isObj(get(raw, 'header', 'musicImmersiveHeaderRenderer'))) page.bannerUrl = sized(photo, 1440, 600)
  }

  let musicShelves = 0
  for (const section of Array.isArray(sections) ? sections : []) {
    const shelf = get(section, 'musicShelfRenderer')
    if (isObj(shelf)) {
      musicShelves++
      const rows = (Array.isArray(shelf.contents) ? shelf.contents : []).map((row) => get(row, 'musicResponsiveListItemRenderer')).filter(isObj)
      const tracks = parseMusicTracks({ contents: shelf.contents ?? [] })
      const plays = new Map(rows.map((row) => [get(row, 'playlistItemData', 'videoId'), playsOf(row)]))
      page.popular = tracks.map((track) => ({ ...track, plays: plays.get(track.id) ?? null }))
      const link = get(shelf, 'title', 'runs', 0, 'navigationEndpoint', 'browseEndpoint', 'browseId')
      if (typeof link === 'string' && link.startsWith('VL')) page.songsPlaylistId = link
      continue
    }
    const about = get(section, 'musicDescriptionShelfRenderer')
    if (isObj(about)) {
      page.about = text(about.description)
      page.views = text(about.subheader)
      continue
    }
    const carousel = get(section, 'musicCarouselShelfRenderer')
    if (!isObj(carousel)) continue
    const title = text(get(carousel, 'header', 'musicCarouselShelfBasicHeaderRenderer', 'title')) ?? ''
    const items = (Array.isArray(carousel.contents) ? carousel.contents : []).map((item) => get(item, 'musicTwoRowItemRenderer')).filter(isObj)
    const pageType = (item: Obj) => get(item, 'navigationEndpoint', 'browseEndpoint', 'browseEndpointContextSupportedConfigs', 'browseEndpointContextMusicConfig', 'pageType')
    const first = items[0]
    if (!first) continue

    if (pageType(first) === 'MUSIC_PAGE_TYPE_ALBUM') {
      musicShelves++
      const single = /single|ep/i.test(title)
      const releases = items.flatMap((item) => release(item, single ? 'Single' : 'Album') ?? [])
      if (single) page.singles.push(...releases)
      else page.albums.push(...releases)
    } else if (pageType(first) === 'MUSIC_PAGE_TYPE_ARTIST') {
      page.related = items.flatMap((item) => relatedArtist(item) ?? [])
    } else if (pageType(first) === 'MUSIC_PAGE_TYPE_PLAYLIST') {
      const lists = items.flatMap((item) => playlist(item) ?? [])
      if (/^featured/i.test(title)) page.featuredOn = lists
      else page.playlists.push(...lists)
    } else if (get(first, 'navigationEndpoint', 'watchEndpoint')) {
      // Videos and Live performances: both are videos by this artist.
      page.videos.push(...items.flatMap((item) => video(item, artist) ?? []))
    }
  }

  return musicShelves > 0 ? page : null
}

/** The artist page for a channel id, or null when that channel is not an artist. */
export async function artistPage(id: string): Promise<ArtistPage | null> {
  const page = parseArtistPage(id, await music('browse', { browseId: id }))
  if (!page) return null
  const { songsPlaylistId, ...rest } = page
  if (songsPlaylistId) {
    // Top songs rows carry plays but no length; the full songs list has the lengths.
    const songs = await music('browse', { browseId: songsPlaylistId }).then(parseMusicTracks, () => [] as Track[])
    const lengths = new Map(songs.map((song) => [song.id, song.durationMs]))
    rest.popular = rest.popular.map((track): PopularTrack => ({ ...track, durationMs: track.durationMs ?? lengths.get(track.id) ?? null }))
    rest.songs = songs
  }
  if (!rest.songs.length) rest.songs = rest.popular
  return rest
}
