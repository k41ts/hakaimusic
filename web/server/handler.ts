/**
 * The one HTTP entry point the client talks to: `/api/yt?op=…`. Shared by the Vercel function in
 * `api/yt.ts` and the Vite dev middleware, so local and deployed behave the same.
 */
import { artistPage } from './artist.ts'
import { explorePage, moodPage } from './explore.ts'
import { innertube, suggestions, UpstreamError } from './innertube.ts'
import { artistPhoto, artistSongs, MUSIC_SONGS_PARAMS, music, parseMusicTracks, searchArtists, videoLyrics } from './music.ts'
import { findContinuation, headerThumbnail, headerTitle, parseResults, parseTracks } from './parse.ts'
import { mergeTracks, songsQuery } from './search.ts'
import { forbidden, fromOwnPage } from './origin.ts'
import type { ChannelSummary, RemoteCollection, SearchFilter, SearchPage } from '../src/lib/types.ts'

const FILTER_PARAMS: Record<SearchFilter, string | null> = {
  all: null,
  songs: 'EgIQAQ==',
  playlists: 'EgIQAw==',
  channels: 'EgIQAg==',
}
const CHANNEL_VIDEOS_PARAMS = 'EgZ2aWRlb3M='

const VIDEO_ID = /^[A-Za-z0-9_-]{11}$/
const PLAYLIST_ID = /^[A-Za-z0-9_-]{2,64}$/
const CHANNEL_ID = /^UC[A-Za-z0-9_-]{22}$/
const MAX_QUERY = 200
const MAX_TOKEN = 4096

class BadRequest extends Error {}

function param(url: URL, name: string, max = MAX_QUERY): string | null {
  const value = url.searchParams.get(name)?.trim()
  if (!value) return null
  if (value.length > max) throw new BadRequest(`${name} too long`)
  return value
}

function required(url: URL, name: string, pattern?: RegExp): string {
  const value = param(url, name)
  if (!value) throw new BadRequest(`missing ${name}`)
  if (pattern && !pattern.test(value)) throw new BadRequest(`bad ${name}`)
  return value
}

/** A page of YouTube Music's songs, the plain search's results, or both. */
function mergedPage(filter: SearchFilter, q: string, songs: Record<string, unknown> | null, web: Record<string, unknown> | null, artists: ChannelSummary[]): SearchPage {
  const webResults = web ? parseResults(web) : []
  const videos = webResults.flatMap((r) => (r.kind === 'track' ? [r.track] : []))
  const found = songs ? parseMusicTracks(songs) : []
  // The Songs filter keeps YouTube Music's own order.
  const tracks = filter === 'all' ? mergeTracks(q, found, videos) : found
  const musicToken = (songs && findContinuation(songs)) || ''
  const webToken = (web && findContinuation(web)) || ''
  return {
    results: [
      ...artists.map((channel) => ({ kind: 'channel' as const, channel })),
      ...tracks.map((track) => ({ kind: 'track' as const, track })),
      ...webResults.filter((r) => r.kind !== 'track'),
    ],
    continuation: !musicToken && !webToken ? null : filter === 'all' ? `m:${musicToken}|${webToken}` : `m:${musicToken}`,
  }
}

async function route(url: URL): Promise<{ body: unknown; maxAge: number }> {
  const op = url.searchParams.get('op')
  // Room for two: an "All" search carries one token for each of its two searches.
  const continuation = param(url, 'continuation', MAX_TOKEN * 2)

  switch (op) {
    case 'search': {
      const q = required(url, 'q')
      const filter = (url.searchParams.get('filter') ?? 'all') as SearchFilter
      if (!(filter in FILTER_PARAMS)) throw new BadRequest('bad filter')
      // Songs come from YouTube Music: real artists, album art, no trailers or compilations.
      // "All" adds the plain search's videos, for uploads YouTube Music does not have.
      // These continuation tokens carry an `m:` prefix so the next page goes back to both.
      if (filter === 'songs' || filter === 'all') {
        if (continuation?.startsWith('m:')) {
          const [musicToken, webToken] = continuation.slice(2).split('|')
          const [songs, web] = await Promise.allSettled([
            musicToken ? music('search', { continuation: musicToken }) : Promise.resolve(null),
            webToken ? innertube('search', { continuation: webToken }) : Promise.resolve(null),
          ])
          const songsRaw = songs.status === 'fulfilled' ? songs.value : null
          const webRaw = web.status === 'fulfilled' ? web.value : null
          // With nothing to show, fail: an empty page would end the list for good.
          if (!songsRaw && !webRaw) {
            if (web.status === 'rejected') throw web.reason
            if (songs.status === 'rejected') throw songs.reason
          }
          return { body: mergedPage(filter, q, songsRaw, webRaw, []), maxAge: 600 }
        }
        if (!continuation) {
          let webError: unknown
          const [songs, web, artists] = await Promise.all([
            music('search', { query: songsQuery(q), params: MUSIC_SONGS_PARAMS }).catch(() => null),
            filter === 'all'
              ? innertube('search', { query: q }).catch((error: unknown) => {
                  webError = error
                  return null
                })
              : Promise.resolve(null),
            filter === 'all' ? searchArtists(q).catch(() => []) : Promise.resolve([]),
          ])
          const found = songs !== null && parseMusicTracks(songs).length > 0
          // The web search's failure only matters when YouTube Music has no songs either.
          if (webError && !found) throw webError
          if (found || filter === 'all') return { body: mergedPage(filter, q, songs, web, artists), maxAge: 600 }
          // YouTube Music found nothing or refused: the plain search below still answers.
        }
      }
      const params = FILTER_PARAMS[filter]
      const raw = continuation
        ? await innertube('search', { continuation })
        : await innertube('search', { query: q, ...(params ? { params } : {}) })
      const page: SearchPage = { results: parseResults(raw), continuation: findContinuation(raw) }
      return { body: page, maxAge: 600 }
    }
    case 'suggest': {
      const q = required(url, 'q')
      return { body: await suggestions(q), maxAge: 3600 }
    }
    case 'related': {
      const id = required(url, 'id', VIDEO_ID)
      if (!continuation) {
        // YouTube Music's radio for this song: its artist first, then the artists around it.
        const radio = await music('next', { videoId: id, playlistId: `RDAMVM${id}` }).catch(() => null)
        const tracks = radio ? parseMusicTracks(radio).filter((t) => t.id !== id) : []
        if (tracks.length >= 5) return { body: { tracks, continuation: null }, maxAge: 3600 }
      }
      const raw = continuation
        ? await innertube('next', { continuation })
        : await innertube('next', { videoId: id })
      const tracks = parseTracks(raw).filter((t) => t.id !== id)
      return { body: { tracks, continuation: findContinuation(raw) }, maxAge: 3600 }
    }
    case 'playlist': {
      const id = required(url, 'id', PLAYLIST_ID)
      const browseId = id.startsWith('VL') ? id : `VL${id}`
      const raw = continuation
        ? await innertube('browse', { continuation })
        : await innertube('browse', { browseId })
      const collection: RemoteCollection = {
        id,
        // YouTube titles an album's playlist "Album - Teh Hijau".
        title: continuation ? null : (headerTitle(raw)?.replace(/^Album\s+-\s+/, '') ?? null),
        thumbnailUrl: continuation ? null : headerThumbnail(raw),
        tracks: parseTracks(raw),
        continuation: findContinuation(raw),
      }
      return { body: collection, maxAge: 1800 }
    }
    case 'artist': {
      const id = param(url, 'id', 40)
      if (id && !CHANNEL_ID.test(id)) throw new BadRequest('bad id')
      const name = param(url, 'name', 200)
      if (!id && !name) throw new BadRequest('id or name required')
      return { body: await artistPhoto(id, name), maxAge: 86_400 }
    }
    case 'explore':
      return { body: await explorePage(), maxAge: 3600 }
    case 'mood': {
      const params = required(url, 'params', /^[A-Za-z0-9_%=-]{8,200}$/)
      return { body: await moodPage(params), maxAge: 21_600 }
    }
    case 'lyrics': {
      // YouTube Music's own words for this video; the client asks only when LRCLIB had no match.
      const id = required(url, 'id', VIDEO_ID)
      return { body: { lyrics: await videoLyrics(id) }, maxAge: 86_400 }
    }
    case 'artistPage': {
      // { artist: null } for a channel that is not an artist, so the client shows it as a channel.
      const id = required(url, 'id', CHANNEL_ID)
      return { body: { artist: await artistPage(id) }, maxAge: 3600 }
    }
    case 'channel': {
      const id = required(url, 'id', CHANNEL_ID)
      const raw = continuation
        ? await innertube('browse', { continuation })
        : await innertube('browse', { browseId: id, params: CHANNEL_VIDEOS_PARAMS })
      const collection: RemoteCollection = {
        id,
        // "Tulus - Topic" is YouTube's name for the channel it makes for an artist's releases.
        title: continuation ? null : (headerTitle(raw)?.replace(/\s+-\s+Topic$/, '') ?? null),
        thumbnailUrl: continuation ? null : headerThumbnail(raw),
        tracks: parseTracks(raw),
        continuation: findContinuation(raw),
      }
      if (!continuation && collection.tracks.length === 0) {
        // A Topic channel has no Videos tab: its songs are on the artist's YouTube Music page.
        collection.tracks = await artistSongs(id).catch(() => [])
        collection.continuation = null
      }
      return { body: collection, maxAge: 1800 }
    }
    default:
      throw new BadRequest('unknown op')
  }
}

function json(body: unknown, status: number, maxAge = 0): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      // The CDN holds identical queries; browsers keep them briefly.
      'Cache-Control': maxAge > 0 ? `public, max-age=60, s-maxage=${maxAge}, stale-while-revalidate=${maxAge}` : 'no-store',
    },
  })
}

export async function handle(request: Request): Promise<Response> {
  if (request.method !== 'GET') return json({ error: 'method not allowed' }, 405)
  if (!fromOwnPage(request)) return forbidden()
  try {
    const { body, maxAge } = await route(new URL(request.url))
    return json(body, 200, maxAge)
  } catch (error) {
    if (error instanceof BadRequest) return json({ error: error.message }, 400)
    if (error instanceof UpstreamError) return json({ error: 'upstream refused' }, 502)
    if (error instanceof Error && error.name === 'TimeoutError') return json({ error: 'upstream timeout' }, 504)
    console.error('yt handler failed', error)
    return json({ error: 'internal error' }, 500)
  }
}
