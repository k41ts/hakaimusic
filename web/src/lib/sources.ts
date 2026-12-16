/**
 * Where a song's audio comes from. Two sources; which goes first depends on where the app runs
 * (VITE_AUDIO_PRIMARY overrides): direct on localhost, Invidious on a deployed site.
 *
 * - Direct: `/api/stream`, our own server resolving the stream as the visionOS client. From a
 *    data-centre host such as Vercel, YouTube answers LOGIN_REQUIRED. Even on a home connection
 *    googlevideo now serves only the first megabyte or so without a PO token (December 2026), so
 *    direct is probed at the end of the file and skipped for a while when that is refused.
 * - Invidious: a public Invidious instance, asked from the browser (their API allows any origin).
 *    With `local=true` the instance relays the audio itself, so the browser plays it from the
 *    instance and never from YouTube's player. Public instances come and go: the list is fetched
 *    from api.invidious.io and instances that fail are rested for a while.
 *
 * Neither source shows ads. Songs played through Invidious are visible to that instance's operator,
 * and so is the song a reloaded page would resume: its stream is looked up as the page opens.
 */

export type SourceKey = 'direct' | `inv:${string}`

export interface AudioSource {
  url: string
  key: SourceKey
}

export class NoSource extends Error {}

/**
 * A data-centre host (Vercel) is refused by YouTube, so a deployed build asks Invidious first and
 * keeps its own stream only as a last resort; a dev server on a home connection does the reverse.
 */
const PRIMARY: 'direct' | 'invidious' =
  import.meta.env.VITE_AUDIO_PRIMARY === 'direct' || import.meta.env.VITE_AUDIO_PRIMARY === 'invidious'
    ? import.meta.env.VITE_AUDIO_PRIMARY
    : import.meta.env.DEV
      ? 'direct'
      : 'invidious'

const DIRECT_BLOCK_KEY = 'hakai.directBlockedUntil'
const DIRECT_BLOCK_MS = 15 * 60 * 1000
const HOST_REST_MS = 10 * 60 * 1000
const LIST_TTL_MS = 60 * 60 * 1000
const MAX_HOSTS_PER_TRY = 6
/** Per lookup. A healthy instance answers in 1-2 s; past this one is not going to help. */
const INSTANCE_TIMEOUT_MS = 5_000

/** Used when the instance list itself can't be fetched. Checked 2026-12-13. */
const FALLBACK_HOSTS = ['yt.chocolatemoo53.com', 'inv.nadeko.net', 'invidious.nerdvpn.de', 'invidious.tiekoetter.com']

const restingUntil = new Map<string, number>()
let lastGoodHost: string | null = null
let hostList: { hosts: string[]; at: number } | null = null

function directBlocked(): boolean {
  return Number(sessionStorage.getItem(DIRECT_BLOCK_KEY) ?? 0) > Date.now()
}

async function tryDirect(videoId: string): Promise<AudioSource | null> {
  const url = `/api/stream?id=${encodeURIComponent(videoId)}`
  try {
    // The last two bytes, not the first: the server resolves (and caches) the stream either way,
    // but without a PO token googlevideo serves only the first megabyte or so of it and refuses
    // the rest. A probe at the start passed, the song played a second, hit that wall on the
    // element's next range request and only then went to Invidious, so every song paid for the
    // detour. If the end of the file comes back, all of it will. Measured 2026-12-16.
    const response = await fetch(url, { headers: { Range: 'bytes=-2' }, signal: AbortSignal.timeout(6_000) })
    if (response.status === 206 || response.status === 200) {
      await response.body?.cancel()
      return { url, key: 'direct' }
    }
    const text = await response.text()
    // The host is refused as a whole, not this song: stop asking for a while. A 502 is googlevideo
    // refusing the range, which holds for every song until the server can mint a token.
    if (text.includes('LOGIN_REQUIRED') || response.status === 404 || response.status === 502) {
      sessionStorage.setItem(DIRECT_BLOCK_KEY, String(Date.now() + DIRECT_BLOCK_MS))
    }
  } catch {
    /* network error or timeout: fall through to Invidious */
  }
  return null
}

interface InstanceEntry {
  type?: string
  api?: boolean | null
}

/** Hosts on overlay networks (Yggdrasil, Tor, I2P, Lokinet) that a normal browser cannot reach. */
const UNREACHABLE = /\.(ygg|onion|i2p|loki)$/i

/**
 * The instance list and the instance that last worked survive a reload: without them the first
 * song of every visit waited a second on api.invidious.io before it could ask anyone.
 */
const STATE_KEY = 'hakai.invidious'

function loadState() {
  try {
    const saved = JSON.parse(localStorage.getItem(STATE_KEY) ?? 'null') as { hosts?: string[]; at?: number; good?: string } | null
    if (saved?.hosts?.length && typeof saved.at === 'number') hostList = { hosts: saved.hosts, at: saved.at }
    if (typeof saved?.good === 'string') lastGoodHost = saved.good
  } catch {
    /* storage off or unreadable: start cold */
  }
}

function saveState() {
  try {
    localStorage.setItem(STATE_KEY, JSON.stringify({ hosts: hostList?.hosts, at: hostList?.at, good: lastGoodHost }))
  } catch {
    /* storage full or off: the state just doesn't outlive the page */
  }
}

if (typeof localStorage !== 'undefined') loadState()

let listRequest: Promise<string[]> | null = null

async function instances(): Promise<string[]> {
  if (hostList && Date.now() - hostList.at < LIST_TTL_MS) return hostList.hosts
  // A stale list still beats waiting: use it now and refresh it behind.
  const refresh = (listRequest ??= fetchInstances().finally(() => (listRequest = null)))
  return hostList ? hostList.hosts : refresh
}

async function fetchInstances(): Promise<string[]> {
  try {
    const response = await fetch('https://api.invidious.io/instances.json?sort_by=health', {
      signal: AbortSignal.timeout(8_000),
    })
    const list = (await response.json()) as [string, InstanceEntry][]
    // Instances that report a working API first; the rest after, since the flag lags reality.
    const https = list.filter(([name, info]) => info.type === 'https' && !UNREACHABLE.test(name))
    const ordered = [...https.filter(([, i]) => i.api === true), ...https.filter(([, i]) => i.api !== true)]
    const hosts = ordered.map(([name]) => name)
    hostList = { hosts: hosts.length ? hosts : FALLBACK_HOSTS, at: Date.now() }
  } catch {
    // Keep a stale list over the short fallback one; retry on the next lookup.
    if (!hostList) hostList = { hosts: FALLBACK_HOSTS, at: 0 }
  }
  saveState()
  return hostList.hosts
}

/** Fetches the instance list now, so the first song does not wait for it. Call once at start. */
export function warmSources() {
  void instances()
}

interface InvidiousFormat {
  type?: string
  url?: string
  itag?: string | number
  bitrate?: string | number
}

/** AAC in MP4 first (plays everywhere, Safari included), then the best other audio. */
export function pickInvidiousAudio(formats: InvidiousFormat[]): InvidiousFormat | null {
  const audio = formats.filter((f) => f.url && f.type?.startsWith('audio/'))
  const byBitrate = (a: InvidiousFormat, b: InvidiousFormat) => Number(b.bitrate ?? 0) - Number(a.bitrate ?? 0)
  return (
    audio.find((f) => String(f.itag) === '140') ??
    audio.filter((f) => f.type!.startsWith('audio/mp4')).sort(byBitrate)[0] ??
    audio.sort(byBitrate)[0] ??
    null
  )
}

async function tryInstance(host: string, videoId: string): Promise<AudioSource | null> {
  try {
    const response = await fetch(
      `https://${host}/api/v1/videos/${encodeURIComponent(videoId)}?local=true&fields=adaptiveFormats,error`,
      { signal: AbortSignal.timeout(INSTANCE_TIMEOUT_MS) },
    )
    if (!response.ok) return null
    const data = (await response.json()) as { adaptiveFormats?: InvidiousFormat[]; error?: string }
    const format = pickInvidiousAudio(data.adaptiveFormats ?? [])
    if (!format?.url) return null
    return { url: new URL(format.url, `https://${host}`).toString(), key: `inv:${host}` }
  } catch {
    return null
  }
}

/**
 * The first source that answers for [videoId], skipping any in [skip] (ones that already failed
 * to play this song).
 */
export async function resolveSource(videoId: string, skip: ReadonlySet<SourceKey> = new Set()): Promise<AudioSource> {
  if (skip.size === 0) {
    const early = ahead.get(videoId)
    ahead.delete(videoId)
    if (early && Date.now() - early.at < AHEAD_TTL_MS) {
      const source = await early.source.catch(() => null)
      if (source) return source
    }
  }
  return findSource(videoId, skip)
}

/** Stream addresses found before they were needed, so the next song starts without the lookup. */
const ahead = new Map<string, { at: number; source: Promise<AudioSource> }>()
/** Well inside the time a stream address stays valid. */
const AHEAD_TTL_MS = 20 * 60_000

/** Looks the song's stream up now, for a later resolveSource. Keeps only the latest few. */
export function prefetchSource(videoId: string) {
  if (ahead.has(videoId)) return
  const source = findSource(videoId, new Set())
  source.catch(() => ahead.delete(videoId))
  ahead.set(videoId, { at: Date.now(), source })
  while (ahead.size > 3) ahead.delete(ahead.keys().next().value!)
}

async function findSource(videoId: string, skip: ReadonlySet<SourceKey>): Promise<AudioSource> {
  const direct = async () => (!skip.has('direct') && !directBlocked() ? tryDirect(videoId) : null)
  if (PRIMARY === 'direct') {
    return (await direct()) ?? (await tryInvidious(videoId, skip)) ?? fail()
  }
  return (await tryInvidious(videoId, skip)) ?? (await direct()) ?? fail()
}

function fail(): never {
  throw new NoSource('no source answered')
}

async function tryInvidious(videoId: string, skip: ReadonlySet<SourceKey>): Promise<AudioSource | null> {
  const now = Date.now()
  const all = await instances()
  const candidates = [...(lastGoodHost ? [lastGoodHost] : []), ...all.filter((h) => h !== lastGoodHost)]
    .filter((host) => !skip.has(`inv:${host}`) && (restingUntil.get(host) ?? 0) <= now)
    .slice(0, MAX_HOSTS_PER_TRY)

  // All at once, first answer wins: one after another, a few dead instances cost half a minute.
  // The last good one gets a short head start, so a working instance keeps being reused.
  const ask = async (host: string, delay: number): Promise<AudioSource> => {
    if (delay) await new Promise((resolve) => setTimeout(resolve, delay))
    const source = await tryInstance(host, videoId)
    if (source) return source
    restingUntil.set(host, Date.now() + HOST_REST_MS)
    if (lastGoodHost === host) lastGoodHost = null
    throw new Error(host)
  }
  if (!candidates.length) return null
  try {
    const source = await Promise.any(candidates.map((host, i) => ask(host, host === lastGoodHost || i === 0 ? 0 : 400)))
    lastGoodHost = source.key.slice(4)
    saveState()
    return source
  } catch {
    return null
  }
}

/** When each instance last got a song to play. */
const playedAt = new Map<string, number>()

/** An instance whose audio started: one failure soon after is that song's, not the instance's. */
export function reportPlayed(key: SourceKey) {
  if (key.startsWith('inv:')) playedAt.set(key.slice(4), Date.now())
}

/**
 * An instance whose audio failed to play: rest it so the next song goes elsewhere — unless it
 * played a song in the last few minutes. Often it is the only instance answering, and resting it
 * for one bad upload sent every song after it to the YouTube player for ten minutes. The song
 * that failed still skips it (the engine keeps its own list).
 */
export function reportFailed(key: SourceKey) {
  if (!key.startsWith('inv:')) return
  const host = key.slice(4)
  if (Date.now() - (playedAt.get(host) ?? 0) < HOST_REST_MS) return
  restingUntil.set(host, Date.now() + HOST_REST_MS)
  if (lastGoodHost === host) {
    lastGoodHost = null
    saveState()
  }
}
