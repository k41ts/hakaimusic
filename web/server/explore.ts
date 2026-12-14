/**
 * YouTube Music's Explore, Charts and Moods & genres pages, for the Search tab's "Browse all".
 *
 * Explore carries Trending, New albums & singles and the mood buttons; Charts carries Top artists
 * and the chart playlists. Both are read the same way as an artist page (see `artist.ts`): every
 * shelf is optional, because which ones a region gets is up to YouTube.
 */
import { lastThumbnail, playlist, release, text } from './artist.ts'
import { music, parseMusicTracks } from './music.ts'
import type { ArtistSummary, ExplorePage, Mood, MoodPage } from '../src/lib/types.ts'

type Obj = Record<string, unknown>
const isObj = (value: unknown): value is Obj => typeof value === 'object' && value !== null && !Array.isArray(value)
const get = (node: unknown, ...path: (string | number)[]): unknown =>
  path.reduce<unknown>((at, key) => (isObj(at) || Array.isArray(at) ? (at as Record<string | number, unknown>)[key] : undefined), node)

const PERSON_PHOTO = /^https:\/\/(yt3|lh3)\.googleusercontent\.com\//

function sections(raw: Obj): Obj[] {
  const list = get(raw, 'contents', 'singleColumnBrowseResultsRenderer', 'tabs', 0, 'tabRenderer', 'content', 'sectionListRenderer', 'contents')
  return Array.isArray(list) ? list.filter(isObj) : []
}

/** A shelf's title and its items, whether it is a carousel or a grid. */
function shelf(section: Obj): { title: string; items: Obj[] } | null {
  const carousel = get(section, 'musicCarouselShelfRenderer')
  const grid = get(section, 'gridRenderer')
  const body = isObj(carousel) ? carousel : isObj(grid) ? grid : null
  if (!body) return null
  const title = text(get(body, 'header', 'musicCarouselShelfBasicHeaderRenderer', 'title')) ?? text(get(body, 'header', 'gridHeaderRenderer', 'title')) ?? ''
  const raw = (body.contents ?? body.items) as unknown
  return { title, items: Array.isArray(raw) ? raw.filter(isObj) : [] }
}

function mood(item: Obj): Mood | null {
  const button = get(item, 'musicNavigationButtonRenderer')
  if (!isObj(button)) return null
  const endpoint = get(button, 'clickCommand', 'browseEndpoint')
  const params = get(endpoint, 'params')
  if (get(endpoint, 'browseId') !== 'FEmusic_moods_and_genres_category' || typeof params !== 'string') return null
  const title = text(button.buttonText)
  if (!title) return null
  const stripe = get(button, 'solid', 'leftStripeColor')
  const color = typeof stripe === 'number' ? `#${(stripe & 0xffffff).toString(16).padStart(6, '0')}` : null
  return { title, params, color }
}

function topArtist(item: Obj): ArtistSummary | null {
  const row = get(item, 'musicResponsiveListItemRenderer')
  if (!isObj(row)) return null
  const id = get(row, 'navigationEndpoint', 'browseEndpoint', 'browseId')
  const columns = Array.isArray(row.flexColumns) ? row.flexColumns : []
  const name = text(get(columns[0], 'musicResponsiveListItemFlexColumnRenderer', 'text'))
  if (typeof id !== 'string' || !/^UC[\w-]{22}$/.test(id) || !name) return null
  const thumb = lastThumbnail(row.thumbnail)
  return {
    id,
    name,
    photoUrl: thumb && PERSON_PHOTO.test(thumb) ? `${thumb.replace(/=[^/=]*$/, '')}=w320-h320-p-l90-rj` : thumb,
    audience: text(get(columns[1], 'musicResponsiveListItemFlexColumnRenderer', 'text')),
  }
}

export async function explorePage(): Promise<ExplorePage> {
  const [explore, charts] = await Promise.all([
    music('browse', { browseId: 'FEmusic_explore' }),
    music('browse', { browseId: 'FEmusic_charts' }).catch(() => ({}) as Obj),
  ])
  const page: ExplorePage = { trending: [], newReleases: [], topArtists: [], charts: [], moods: [] }
  for (const section of [...sections(explore), ...sections(charts)]) {
    const found = shelf(section)
    if (!found) continue
    const moods = found.items.flatMap((item) => mood(item) ?? [])
    if (moods.length) {
      page.moods.push(...moods)
      continue
    }
    const twoRows = found.items.map((item) => get(item, 'musicTwoRowItemRenderer')).filter(isObj)
    const pageType = (item: Obj) => get(item, 'navigationEndpoint', 'browseEndpoint', 'browseEndpointContextSupportedConfigs', 'browseEndpointContextMusicConfig', 'pageType')
    if (twoRows[0] && pageType(twoRows[0]) === 'MUSIC_PAGE_TYPE_ALBUM') {
      page.newReleases.push(...twoRows.flatMap((item) => release(item, 'Album') ?? []))
    } else if (twoRows[0] && pageType(twoRows[0]) === 'MUSIC_PAGE_TYPE_PLAYLIST') {
      page.charts.push(...twoRows.flatMap((item) => playlist(item) ?? []))
    } else if (/artist/i.test(found.title)) {
      page.topArtists.push(...found.items.flatMap((item) => topArtist(item) ?? []))
    } else if (/trending/i.test(found.title)) {
      page.trending.push(...parseMusicTracks({ contents: found.items }))
    }
  }
  return page
}

/** One mood or genre: YouTube Music's playlists for it, shelf by shelf. */
export async function moodPage(params: string): Promise<MoodPage> {
  const raw = await music('browse', { browseId: 'FEmusic_moods_and_genres_category', params })
  const title = text(get(raw, 'header', 'musicHeaderRenderer', 'title')) ?? 'Mood'
  const result: MoodPage = { title, sections: [] }
  for (const section of sections(raw)) {
    const found = shelf(section)
    if (!found) continue
    const playlists = found.items
      .map((item) => get(item, 'musicTwoRowItemRenderer'))
      .filter(isObj)
      .flatMap((item) => playlist(item) ?? [])
    if (playlists.length) result.sections.push({ title: found.title, playlists })
  }
  return result
}
