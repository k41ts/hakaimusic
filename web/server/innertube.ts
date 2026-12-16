/**
 * Server-side InnerTube transport for the web app.
 *
 * A browser cannot call youtubei/v1 itself: the preflight is answered 403 with no
 * Access-Control-Allow-Origin, so every discovery request goes through here. This is the same WEB
 * identity the Android app's InnerTubeClient uses for discovery, with the API key, client version
 * and visitor id scraped from a live page and cached, falling back to a baked pair when the scrape
 * fails.
 *
 * Streams are never resolved here. The web player is the YouTube IFrame player, so this file only
 * ever returns metadata.
 */

const BASE_URL = 'https://www.youtube.com/youtubei/v1'
const ORIGIN = 'https://www.youtube.com'
const SUGGEST_URL = 'https://suggestqueries.google.com/complete/search'
const USER_AGENT =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'

const FALLBACK_API_KEY = 'AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8'
const FALLBACK_CLIENT_VERSION = '2.20251201.00.00'
const CONFIG_TTL_MS = 6 * 60 * 60 * 1000
const REQUEST_TIMEOUT_MS = 10_000

interface ClientConfig {
  apiKey: string
  clientVersion: string
  visitorData: string | null
  fetchedAt: number
}

let cached: ClientConfig | null = null
let inflight: Promise<ClientConfig> | null = null

export class UpstreamError extends Error {
  readonly status: number
  constructor(message: string, status: number) {
    super(message)
    this.status = status
  }
}

async function scrapeConfig(): Promise<ClientConfig> {
  const response = await fetch(ORIGIN, {
    headers: { 'User-Agent': USER_AGENT, 'Accept-Language': 'en-US,en;q=0.9' },
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  })
  if (!response.ok) throw new Error(`config scrape HTTP ${response.status}`)
  const html = await response.text()
  const apiKey = /"INNERTUBE_API_KEY"\s*:\s*"([^"]+)"/.exec(html)?.[1]
  const clientVersion = /"INNERTUBE_CONTEXT_CLIENT_VERSION"\s*:\s*"([^"]+)"/.exec(html)?.[1]
  if (!apiKey || !clientVersion) throw new Error('config scrape found no key')
  const rawVisitor = /"visitorData"\s*:\s*"([^"]+)"/.exec(html)?.[1]
  let visitorData: string | null = null
  if (rawVisitor) {
    try {
      // It sits inside a JSON string literal, escapes and all.
      visitorData = JSON.parse(`"${rawVisitor}"`) as string
    } catch {
      visitorData = null
    }
  }
  return { apiKey, clientVersion, visitorData, fetchedAt: Date.now() }
}

async function clientConfig(): Promise<ClientConfig> {
  if (cached && Date.now() - cached.fetchedAt < CONFIG_TTL_MS) return cached
  // One scrape at a time: a cold instance taking a burst of requests should not fetch the
  // homepage once per request.
  inflight ??= scrapeConfig()
    .catch(() => ({
      apiKey: FALLBACK_API_KEY,
      clientVersion: FALLBACK_CLIENT_VERSION,
      visitorData: null,
      // A failed scrape is retried sooner than a good one is refreshed.
      fetchedAt: Date.now() - CONFIG_TTL_MS + 5 * 60 * 1000,
    }))
    .then((config) => {
      cached = config
      return config
    })
    .finally(() => {
      inflight = null
    })
  return inflight
}

/**
 * Forgets the scraped config, so the next call scrapes a fresh visitor id. A visitor id can go
 * bad while the process lives: every stream minted under it is then served only for its opening
 * megabyte or so, while a fresh one from the same IP gets whole files. Measured 2026-12-16.
 */
export function resetClientConfig() {
  cached = null
}

export type Json = Record<string, unknown>

export async function innertube(endpoint: 'search' | 'browse' | 'next', body: Json): Promise<Json> {
  const config = await clientConfig()
  const payload = {
    context: {
      client: {
        clientName: 'WEB',
        clientVersion: config.clientVersion,
        hl: 'en',
        gl: 'US',
        platform: 'DESKTOP',
        ...(config.visitorData ? { visitorData: config.visitorData } : {}),
      },
    },
    ...body,
  }
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    'User-Agent': USER_AGENT,
    Origin: ORIGIN,
    'X-Goog-Api-Key': config.apiKey,
    'X-Youtube-Client-Name': '1',
    'X-Youtube-Client-Version': config.clientVersion,
  }
  if (config.visitorData) headers['X-Goog-Visitor-Id'] = config.visitorData

  const response = await fetch(`${BASE_URL}/${endpoint}?prettyPrint=false`, {
    method: 'POST',
    headers,
    body: JSON.stringify(payload),
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  })
  if (!response.ok) {
    // A stale scraped config is the usual cause of a 4xx; drop it so the next call re-scrapes.
    if (response.status >= 400 && response.status < 500) cached = null
    throw new UpstreamError(`${endpoint} HTTP ${response.status}`, response.status)
  }
  return (await response.json()) as Json
}

/**
 * The visionOS identity, the one the Android app tries first. Measured 2026-12-13: it is answered
 * with plain `url` fields whose files serve whole under byte ranges, while IOS urls are refused
 * (403) without a PO token and ANDROID_VR is now answered LOGIN_REQUIRED.
 */
export const VISIONOS = {
  name: 'VISIONOS',
  id: '101',
  version: '1.02',
  userAgent:
    'Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15',
  context: { deviceMake: 'Apple', deviceModel: 'RealityDevice17,1', osName: 'visionOS', osVersion: '26.5.23O471' },
} as const

/** Player response for streaming. A stream url is minted for this client and must be fetched as it. */
export async function playerForStreaming(videoId: string): Promise<Json> {
  const config = await clientConfig()
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    'User-Agent': VISIONOS.userAgent,
    Origin: ORIGIN,
    'X-Goog-Api-Key': config.apiKey,
    'X-Youtube-Client-Name': VISIONOS.id,
    'X-Youtube-Client-Version': VISIONOS.version,
  }
  if (config.visitorData) headers['X-Goog-Visitor-Id'] = config.visitorData
  const response = await fetch(`${BASE_URL}/player?prettyPrint=false`, {
    method: 'POST',
    headers,
    body: JSON.stringify({
      context: {
        client: {
          clientName: VISIONOS.name,
          clientVersion: VISIONOS.version,
          hl: 'en',
          gl: 'US',
          ...(config.visitorData ? { visitorData: config.visitorData } : {}),
          ...VISIONOS.context,
        },
      },
      videoId,
      contentCheckOk: true,
      racyCheckOk: true,
    }),
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  })
  if (!response.ok) throw new UpstreamError(`player HTTP ${response.status}`, response.status)
  return (await response.json()) as Json
}

export async function suggestions(query: string): Promise<string[]> {
  const url = `${SUGGEST_URL}?client=firefox&ds=yt&hl=en&q=${encodeURIComponent(query)}`
  const response = await fetch(url, {
    headers: { 'User-Agent': USER_AGENT },
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  })
  if (!response.ok) throw new UpstreamError(`suggest HTTP ${response.status}`, response.status)
  const parsed = (await response.json()) as unknown
  if (!Array.isArray(parsed) || !Array.isArray(parsed[1])) return []
  return (parsed[1] as unknown[]).filter((s): s is string => typeof s === 'string' && s.trim() !== '')
}
