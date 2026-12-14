/**
 * Port of the Android RendererParser: scan the whole renderer tree for renderer types we know,
 * rather than walking fixed paths. YouTube reshuffles shelves far more often than it renames
 * renderers, so a scan degrades to fewer results where a fixed path breaks to zero.
 */
import type { ChannelSummary, PlaylistSummary, SearchResult, Track } from '../src/lib/types.ts'

type Obj = Record<string, unknown>

const TRACK_RENDERERS = new Set([
  'videoRenderer',
  'compactVideoRenderer',
  'gridVideoRenderer',
  'playlistVideoRenderer',
  'playlistPanelVideoRenderer',
])
const MAX_DEPTH = 40

const isObj = (value: unknown): value is Obj =>
  typeof value === 'object' && value !== null && !Array.isArray(value)

function str(node: Obj | undefined, key: string): string | null {
  const value = node?.[key]
  if (typeof value === 'string' && value.trim() !== '') return value
  if (typeof value === 'number') return String(value)
  return null
}

/** InnerTube text is `{simpleText}` or `{runs:[{text}]}`. */
function runs(node: unknown): string | null {
  if (!isObj(node)) return null
  const simple = str(node, 'simpleText')
  if (simple) return simple
  const parts = node.runs
  if (!Array.isArray(parts)) return null
  const joined = parts.map((run) => (isObj(run) ? (str(run, 'text') ?? '') : '')).join('')
  return joined.trim() === '' ? null : joined
}

const text = (node: Obj, key: string) => runs(node[key])

function walk(node: unknown, visit: (key: string, value: Obj) => void, depth = 0): void {
  if (depth > MAX_DEPTH) return
  if (Array.isArray(node)) {
    for (const item of node) walk(item, visit, depth + 1)
  } else if (isObj(node)) {
    for (const [key, value] of Object.entries(node)) {
      if (isObj(value)) visit(key, value)
      walk(value, visit, depth + 1)
    }
  }
}

function findFirst(node: Obj, wanted: string): Obj | null {
  let found: Obj | null = null
  walk(node, (key, value) => {
    if (!found && key === wanted) found = value
  })
  return found
}

function findFirstValue(node: Obj, wanted: string): string | null {
  let found: string | null = null
  walk(node, (_, value) => {
    if (!found) found = str(value, wanted)
  })
  return found
}

function findChannelId(node: Obj): string | null {
  let found: string | null = null
  walk(node, (key, value) => {
    if (!found && key === 'browseEndpoint') found = str(value, 'browseId')
  })
  return found && (found as string).startsWith('UC') ? found : null
}

export function parseDurationLabel(label: string | null): number | null {
  if (!label) return null
  const parts = label.trim().split(':')
  if (parts.length === 0 || parts.length > 3) return null
  let seconds = 0
  for (const part of parts) {
    if (!/^\d+$/.test(part.trim())) return null
    seconds = seconds * 60 + Number(part.trim())
  }
  return seconds * 1000
}

function bestThumbnail(node: Obj): string | null {
  const containers: Obj[] = []
  if (isObj(node.thumbnail)) {
    containers.push(node.thumbnail)
    if (isObj(node.thumbnail.movingThumbnailDetails)) containers.push(node.thumbnail.movingThumbnailDetails)
  }
  containers.push(node)
  let best: { width: number; url: string } | null = null
  for (const container of containers) {
    const thumbs = container.thumbnails
    if (!Array.isArray(thumbs)) continue
    for (const thumb of thumbs) {
      if (!isObj(thumb)) continue
      const url = str(thumb, 'url')
      if (!url) continue
      const width = typeof thumb.width === 'number' ? thumb.width : 0
      if (!best || width > best.width) best = { width, url }
    }
  }
  return best ? normalizeThumb(best.url) : null
}

/** Protocol-relative avatars (`//yt3.ggpht…`) break under https pages without a scheme. */
function normalizeThumb(url: string): string {
  return url.startsWith('//') ? `https:${url}` : url
}

function parseTrack(renderer: Obj): Track | null {
  const id = str(renderer, 'videoId')
  const title = text(renderer, 'title')
  if (!id || !title) return null
  const channel = [renderer.ownerText, renderer.longBylineText, renderer.shortBylineText].find(isObj)
  return {
    id,
    title,
    artist: runs(channel) ?? text(renderer, 'author'),
    channelId: channel ? findChannelId(channel) : null,
    thumbnailUrl: bestThumbnail(renderer) ?? `https://i.ytimg.com/vi/${id}/hqdefault.jpg`,
    durationMs:
      parseDurationLabel(text(renderer, 'lengthText')) ??
      (str(renderer, 'lengthSeconds') ? Number(str(renderer, 'lengthSeconds')) * 1000 : null),
  }
}

function lockupThumbnail(renderer: Obj): string | null {
  const image = findFirst(renderer, 'image')
  const sources = image?.sources
  if (!Array.isArray(sources)) return null
  const urls = sources.map((s) => (isObj(s) ? str(s, 'url') : null)).filter((u): u is string => !!u)
  return urls.length ? normalizeThumb(urls[urls.length - 1]) : null
}

/** `lockupViewModel`, the shape that replaced compactVideoRenderer for related videos. */
function parseLockup(renderer: Obj): Track | null {
  const contentType = str(renderer, 'contentType')
  if (contentType && !contentType.includes('VIDEO')) return null
  const metadata = findFirst(renderer, 'lockupMetadataViewModel')
  if (!metadata) return null
  const title = isObj(metadata.title) ? str(metadata.title, 'content') : null
  if (!title) return null
  const thumb = lockupThumbnail(renderer)
  const id =
    str(renderer, 'contentId') ??
    findFirstValue(renderer, 'videoId') ??
    (thumb ? (/\/vi\/([A-Za-z0-9_-]{11})\//.exec(thumb)?.[1] ?? null) : null)
  if (!id) return null

  let uploader: string | null = null
  const contentMeta = findFirst(metadata, 'contentMetadataViewModel')
  const rows = contentMeta?.metadataRows
  if (Array.isArray(rows) && isObj(rows[0]) && Array.isArray(rows[0].metadataParts)) {
    const part = rows[0].metadataParts[0]
    if (isObj(part) && isObj(part.text)) uploader = str(part.text, 'content')?.trim() || null
  }
  const badge = findFirst(renderer, 'thumbnailBadgeViewModel')
  return {
    id,
    title,
    artist: uploader,
    channelId: findChannelId(metadata),
    thumbnailUrl: thumb ?? `https://i.ytimg.com/vi/${id}/hqdefault.jpg`,
    durationMs: parseDurationLabel(badge ? str(badge, 'text') : null),
  }
}

/** A playlist in the lockup shape YouTube now uses for playlist search results. */
function parseLockupPlaylist(renderer: Obj): PlaylistSummary | null {
  if (!str(renderer, 'contentType')?.includes('PLAYLIST')) return null
  const id = str(renderer, 'contentId')
  // A Mix (RD…) is endless radio that the playlist page cannot open; YouTube Music's own
  // playlists (RDCLAK…) open fine.
  if (id?.startsWith('RD') && !id.startsWith('RDCLAK')) return null
  const metadata = findFirst(renderer, 'lockupMetadataViewModel')
  const title = metadata && isObj(metadata.title) ? str(metadata.title, 'content') : null
  if (!id || !title) return null
  let author: string | null = null
  const rows = findFirst(metadata!, 'contentMetadataViewModel')?.metadataRows
  if (Array.isArray(rows) && isObj(rows[0]) && Array.isArray(rows[0].metadataParts)) {
    const part = rows[0].metadataParts[0]
    if (isObj(part) && isObj(part.text)) author = str(part.text, 'content')?.trim() || null
  }
  const badge = findFirst(renderer, 'thumbnailBadgeViewModel')
  const count = badge ? str(badge, 'text') : null
  return {
    id,
    title,
    author,
    thumbnailUrl: lockupThumbnail(renderer),
    trackCount: count ? Number(count.replace(/\D/g, '')) || null : null,
  }
}

function parsePlaylist(renderer: Obj): PlaylistSummary | null {
  const id = str(renderer, 'playlistId')
  const title = text(renderer, 'title')
  if (!id || !title) return null
  const countText = text(renderer, 'videoCountText')
  return {
    id,
    title,
    author: runs(renderer.longBylineText) ?? runs(renderer.shortBylineText),
    thumbnailUrl: bestThumbnail(renderer) ?? firstNestedThumb(renderer),
    trackCount: str(renderer, 'videoCount')
      ? Number(str(renderer, 'videoCount'))
      : countText
        ? Number(countText.replace(/\D/g, '')) || null
        : null,
  }
}

/** playlistRenderer keeps its art under `thumbnails[0].thumbnails`. */
function firstNestedThumb(renderer: Obj): string | null {
  const outer = renderer.thumbnails
  if (Array.isArray(outer) && isObj(outer[0])) return bestThumbnail(outer[0])
  return null
}

function parseChannel(renderer: Obj): ChannelSummary | null {
  const id = str(renderer, 'channelId')
  const name = text(renderer, 'title')
  if (!id || !name) return null
  const badges = Array.isArray(renderer.ownerBadges) ? renderer.ownerBadges : []
  const verifiedArtist = badges.some((badge) => isObj(badge) && isObj(badge.metadataBadgeRenderer) && badge.metadataBadgeRenderer.style === 'BADGE_STYLE_TYPE_VERIFIED_ARTIST')
  return {
    id,
    name: name.replace(/\s+-\s+Topic$/, ''),
    avatarUrl: bestThumbnail(renderer),
    subtitle: text(renderer, 'videoCountText') ?? text(renderer, 'subscriberCountText'),
    isArtist: verifiedArtist || /\s-\sTopic$/.test(name),
  }
}

export function parseResults(root: Obj): SearchResult[] {
  const results: SearchResult[] = []
  const seen = new Set<string>()
  walk(root, (key, value) => {
    let result: SearchResult | null = null
    if (TRACK_RENDERERS.has(key)) {
      const track = parseTrack(value)
      if (track) result = { kind: 'track', track }
    } else if (key === 'lockupViewModel') {
      const track = parseLockup(value)
      const playlist = track ? null : parseLockupPlaylist(value)
      if (track) result = { kind: 'track', track }
      else if (playlist) result = { kind: 'playlist', playlist }
    } else if (key === 'playlistRenderer' || key === 'gridPlaylistRenderer') {
      const playlist = parsePlaylist(value)
      if (playlist) result = { kind: 'playlist', playlist }
    } else if (key === 'channelRenderer') {
      const channel = parseChannel(value)
      if (channel) result = { kind: 'channel', channel }
    }
    if (!result) return
    const id =
      result.kind === 'track' ? result.track.id : result.kind === 'playlist' ? result.playlist.id : result.channel.id
    if (!seen.has(id)) {
      seen.add(id)
      results.push(result)
    }
  })
  return results
}

export function parseTracks(root: Obj): Track[] {
  return parseResults(root).flatMap((r) => (r.kind === 'track' ? [r.track] : []))
}

export function findContinuation(root: Obj): string | null {
  let token: string | null = null
  walk(root, (key, value) => {
    if (token) return
    if (key === 'continuationCommand') token = str(value, 'token')
    else if (key === 'nextContinuationData' || key === 'reloadContinuationData') token = str(value, 'continuation')
  })
  return token
}

/** Header title for a playlist or channel browse response. */
export function headerTitle(root: Obj): string | null {
  for (const key of ['metadata', 'microformat', 'header']) {
    const node = root[key]
    if (!isObj(node)) continue
    let title: string | null = null
    walk(node, (k, value) => {
      if (title) return
      if (k === 'title') title = runs(value) ?? str(value, 'content')
    })
    if (!title) title = findFirstValue(node, 'title')
    if (title) return title
  }
  return null
}

export function headerThumbnail(root: Obj): string | null {
  for (const key of ['metadata', 'microformat', 'header']) {
    const node = root[key]
    if (!isObj(node)) continue
    let url: string | null = null
    walk(node, (k, value) => {
      if (url) return
      if (k === 'thumbnail' || k === 'avatar') url = bestThumbnail(value) ?? bestThumbnail({ thumbnail: value })
      if (!url && k === 'image') url = lockupThumbnail({ image: value })
    })
    if (url) return url
  }
  return null
}
