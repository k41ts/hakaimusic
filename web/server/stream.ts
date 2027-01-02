/**
 * `/api/stream?id=<videoId>` — the audio itself, so the web app plays a plain `<audio>` element and
 * never YouTube's embedded player (which is where ads would come from).
 *
 * The stream url is resolved here as the visionOS client, the same identity the Android app's
 * DirectStreamResolver uses first. Those urls are bound to the IP and user agent that asked for
 * them, so the browser cannot be handed the url: the bytes come through this function instead.
 *
 * Every request is a byte range, capped at CHUNK bytes. A browser's `<audio>` asks for `bytes=N-`
 * and follows up for the rest, so the cap costs nothing in playback and keeps each invocation
 * short and small — which is what a serverless host needs.
 */
import { forbidden, fromOwnPage } from './origin.ts'
import { playerForStreaming, resetClientConfig, UpstreamError, VISIONOS, type Json } from './innertube.ts'

const VIDEO_ID = /^[A-Za-z0-9_-]{11}$/
const CHUNK = 1024 * 1024
const REQUEST_TIMEOUT_MS = 15_000

interface ResolvedStream {
  url: string
  mimeType: string
  contentLength: number
  /** Unix ms after which the url is no longer worth trying. */
  expiresAt: number
}

const cache = new Map<string, ResolvedStream>()
const MAX_CACHE = 500

export class Unplayable extends Error {}

interface Format {
  itag?: number
  url?: string
  mimeType?: string
  bitrate?: number
  contentLength?: string
}

/**
 * Picks the audio format. AAC in MP4 (itag 140) first: it is the format with the widest browser
 * support, and Opus in WebM is patchy on Apple devices. Playback on Safari/iOS is untested.
 */
export function pickAudio(formats: Format[]): Format | null {
  const audio = formats.filter((f) => f.url && f.mimeType?.startsWith('audio/') && Number(f.contentLength) > 0)
  return (
    audio.find((f) => f.itag === 140) ??
    audio.filter((f) => f.mimeType!.startsWith('audio/mp4')).sort((a, b) => (b.bitrate ?? 0) - (a.bitrate ?? 0))[0] ??
    audio.sort((a, b) => (b.bitrate ?? 0) - (a.bitrate ?? 0))[0] ??
    null
  )
}

async function resolve(videoId: string, fresh = false): Promise<ResolvedStream> {
  const hit = cache.get(videoId)
  if (!fresh && hit && hit.expiresAt > Date.now()) return hit

  let stream: ResolvedStream
  try {
    stream = await mint(videoId)
  } catch (error) {
    // LOGIN_REQUIRED ("confirm you're not a bot") is also what a visitor id that went bad gets
    // answered with. One fresh id is worth a try before the song is given up on.
    if (!(error instanceof Unplayable && error.message === 'LOGIN_REQUIRED')) throw error
    resetClientConfig()
    stream = await mint(videoId)
  }
  if (!(await servesWhole(stream))) {
    // Without a usable visitor id googlevideo serves the opening slice and refuses the rest, and
    // the player would stop a second into the song. A fresh id usually lifts it; if not, say so
    // as a refusal (502), which the app reads as "this server can't stream right now".
    resetClientConfig()
    stream = await mint(videoId)
    if (!(await servesWhole(stream))) throw new UpstreamError('stream refused past the opening slice', 403)
  }
  if (cache.size >= MAX_CACHE) cache.delete(cache.keys().next().value!)
  cache.set(videoId, stream)
  return stream
}

async function mint(videoId: string): Promise<ResolvedStream> {
  const response = await playerForStreaming(videoId)
  const status = (response.playabilityStatus as Json | undefined)?.status
  if (status !== 'OK') throw new Unplayable(String(status ?? 'no playability status'))
  const formats = ((response.streamingData as Json | undefined)?.adaptiveFormats ?? []) as Format[]
  const format = pickAudio(formats)
  if (!format?.url) throw new Unplayable('no audio format with a plain url')

  const expire = Number(new URL(format.url).searchParams.get('expire')) * 1000
  return {
    url: format.url,
    mimeType: format.mimeType!.split(';')[0],
    contentLength: Number(format.contentLength),
    // Well inside the url's own expiry; default to an hour when it does not say.
    expiresAt: (Number.isFinite(expire) && expire > 0 ? expire : Date.now() + 3_600_000) - 10 * 60 * 1000,
  }
}

/** Whether the last two bytes come back: if the end of the file does, all of it will. */
async function servesWhole(stream: ResolvedStream): Promise<boolean> {
  if (stream.contentLength < 2) return true
  const response = await fetchRange(stream, stream.contentLength - 2, stream.contentLength - 1)
  await response.body?.cancel()
  return response.status === 206 || response.status === 200
}

/** `bytes=a-b` → a clamped [start, end]; a missing or odd header means "from the start". */
export function parseRange(header: string | null, total: number): { start: number; end: number } | null {
  let start = 0
  let end = total - 1
  if (header) {
    const match = /^bytes=(\d*)-(\d*)$/.exec(header.trim())
    if (!match) return null
    if (match[1] === '' && match[2] !== '') {
      // Suffix range: the last N bytes.
      start = Math.max(0, total - Number(match[2]))
    } else {
      start = Number(match[1] || 0)
      if (match[2] !== '') end = Math.min(Number(match[2]), total - 1)
    }
  }
  if (start >= total || start > end) return null
  return { start, end: Math.min(end, start + CHUNK - 1) }
}

async function fetchRange(stream: ResolvedStream, start: number, end: number): Promise<Response> {
  return fetch(stream.url, {
    headers: { 'User-Agent': VISIONOS.userAgent, Range: `bytes=${start}-${end}` },
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  })
}

export async function handleStream(request: Request): Promise<Response> {
  if (request.method !== 'GET' && request.method !== 'HEAD') return new Response('method not allowed', { status: 405 })
  if (!fromOwnPage(request)) return forbidden()
  const id = new URL(request.url).searchParams.get('id') ?? ''
  if (!VIDEO_ID.test(id)) return new Response('bad id', { status: 400 })

  try {
    let stream = await resolve(id)
    const range = parseRange(request.headers.get('range'), stream.contentLength)
    if (!range) {
      return new Response(null, { status: 416, headers: { 'Content-Range': `bytes */${stream.contentLength}` } })
    }

    if (request.method === 'HEAD') {
      return new Response(null, {
        status: 200,
        headers: { 'Content-Type': stream.mimeType, 'Content-Length': String(stream.contentLength), 'Accept-Ranges': 'bytes' },
      })
    }

    let upstream = await fetchRange(stream, range.start, range.end)
    if (upstream.status === 403 || upstream.status === 410) {
      // The url aged out or was revoked early: mint a new one once, then give up.
      await upstream.body?.cancel()
      stream = await resolve(id, true)
      upstream = await fetchRange(stream, range.start, range.end)
    }
    if (upstream.status !== 206 && upstream.status !== 200) {
      await upstream.body?.cancel()
      throw new UpstreamError(`stream HTTP ${upstream.status}`, upstream.status)
    }

    const body = new Uint8Array(await upstream.arrayBuffer())
    const end = range.start + body.byteLength - 1
    return new Response(body, {
      status: 206,
      headers: {
        'Content-Type': stream.mimeType,
        'Content-Length': String(body.byteLength),
        'Content-Range': `bytes ${range.start}-${end}/${stream.contentLength}`,
        'Accept-Ranges': 'bytes',
        // Same id, same bytes: the browser may reuse a chunk, a shared cache must not.
        'Cache-Control': 'private, max-age=3600',
      },
    })
  } catch (error) {
    if (error instanceof Unplayable) return new Response(`unplayable: ${error.message}`, { status: 422 })
    if (error instanceof UpstreamError) return new Response('upstream refused', { status: 502 })
    if (error instanceof Error && error.name === 'TimeoutError') return new Response('upstream timeout', { status: 504 })
    console.error('stream failed', error)
    return new Response('internal error', { status: 500 })
  }
}
