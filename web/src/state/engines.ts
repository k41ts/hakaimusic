/**
 * The two ways the web app can make sound, behind one shape — the web twin of the Android app's
 * ExoPlayer / WebView engine pair behind one media session.
 *
 * - AudioEngine (default): a plain `<audio>` element fed by our `/api/stream` or, when that is
 *   blocked, a public Invidious instance (see lib/sources.ts). No YouTube player is
 *   involved, so there is nothing to show an ad in. It is also what lets a phone keep playing with
 *   the screen locked, and it gives the browser a real media session.
 * - EmbedEngine (fallback, on unless the user turns it off): the YouTube IFrame player. It plays
 *   when streaming is blocked, but YouTube may put ads in it.
 */

import { reportFailed, reportPlayed, resolveSource, type AudioSource, type SourceKey } from '../lib/sources.ts'

export type EngineKind = 'audio' | 'embed'

/** Error code for "no source could be found", alongside the MediaError codes 1-4. */
export const NO_SOURCE = -1

/**
 * Audio that has received nothing this long after its source was set is treated as a failed
 * source: an instance can hang instead of refusing. Bytes still arriving (slow, not dead) earn
 * more time, up to START_LIMIT_MS, so a weak phone connection is not mistaken for a dead host.
 */
const START_TIMEOUT_MS = 4_000
const START_LIMIT_MS = 15_000

export interface EngineEvents {
  onPlaying: (kind: EngineKind) => void
  onPaused: (kind: EngineKind) => void
  onBuffering: (kind: EngineKind) => void
  onEnded: (kind: EngineKind) => void
  /** `code` is the IFrame error number, or the MediaError code for audio. */
  onError: (kind: EngineKind, code: number) => void
}

export interface Engine {
  readonly kind: EngineKind
  load(videoId: string, autoplay: boolean): void
  play(): void
  pause(): void
  /** Silence and forget the current item (used when the other engine takes over). */
  stop(): void
  seek(seconds: number): void
  setVolume(percent: number): void
  setMuted(muted: boolean): void
  time(): number
  duration(): number
}

export class AudioEngine implements Engine {
  readonly kind = 'audio' as const
  private readonly audio: HTMLAudioElement
  private stopped = true
  /** Bumped on every load, so a slow lookup for an old song can't take over the element. */
  private generation = 0
  /** The engine paused the last song itself to switch to the next; its pause event is not the listener's. */
  private switching = false
  private source: AudioSource | null = null
  /** Sources that already failed for the current song. */
  private failed = new Set<SourceKey>()
  /** Fires when a source never starts: an instance can hang instead of refusing. */
  private startTimer: ReturnType<typeof setTimeout> | null = null
  /** When the element last received bytes, from its `progress` events. */
  private lastProgress = 0

  constructor(private readonly events: EngineEvents) {
    const audio = new Audio()
    audio.preload = 'auto'
    this.audio = audio
    audio.addEventListener('playing', () => {
      this.clearStartTimer()
      if (this.source) reportPlayed(this.source.key)
      events.onPlaying('audio')
    })
    audio.addEventListener('pause', () => {
      // `pause` also fires at the end and on stop(); only a real pause is reported as one.
      // Nor is the silence this engine makes between two songs.
      if (this.switching) {
        this.switching = false
        return
      }
      if (!audio.ended && !this.stopped && audio.getAttribute('src')) events.onPaused('audio')
    })
    audio.addEventListener('waiting', () => events.onBuffering('audio'))
    audio.addEventListener('progress', () => (this.lastProgress = Date.now()))
    audio.addEventListener('ended', () => events.onEnded('audio'))
    audio.addEventListener('error', () => {
      if (!this.stopped && audio.error && audio.getAttribute('src')) this.fail(audio.error.code)
    })
  }

  private clearStartTimer() {
    if (this.startTimer) clearTimeout(this.startTimer)
    this.startTimer = null
  }

  private fail(code: number) {
    this.clearStartTimer()
    if (this.source) {
      this.failed.add(this.source.key)
      reportFailed(this.source.key)
    }
    this.events.onError('audio', code)
  }

  /** Which source the current song is playing from, for display. */
  get sourceKey(): SourceKey | null {
    return this.source?.key ?? null
  }

  load(videoId: string, autoplay: boolean) {
    this.failed = new Set()
    void this.start(videoId, autoplay, 0)
  }

  /** Same song, next source (the one that just failed is skipped), from where it stopped. */
  reload(videoId: string) {
    void this.start(videoId, true, this.audio.currentTime)
  }

  private async start(videoId: string, autoplay: boolean, at: number) {
    const generation = ++this.generation
    this.stopped = false
    this.events.onBuffering('audio')
    if (at === 0) {
      // A new song: silence the last one now rather than after the lookup, so it does not play on
      // and its position does not show against the new song in the meantime.
      this.clearStartTimer()
      if (!this.audio.paused) {
        this.switching = true
        this.audio.pause()
      }
      this.audio.removeAttribute('src')
      this.audio.load()
    }
    let source: AudioSource
    try {
      source = await resolveSource(videoId, this.failed)
    } catch {
      if (generation === this.generation && !this.stopped) this.events.onError('audio', NO_SOURCE)
      return
    }
    if (generation !== this.generation || this.stopped) return
    this.source = source
    this.audio.src = source.url
    if (at > 0) this.audio.currentTime = at
    if (autoplay) {
      this.play()
      this.clearStartTimer()
      const setAt = Date.now()
      this.lastProgress = 0
      const check = () => {
        if (generation !== this.generation || this.stopped || !this.audio.paused) return
        if (this.audio.readyState >= HTMLMediaElement.HAVE_FUTURE_DATA) return // ready, only waiting on autoplay
        const now = Date.now()
        if (now - this.lastProgress < START_TIMEOUT_MS / 2 && now - setAt < START_LIMIT_MS) {
          this.startTimer = setTimeout(check, START_TIMEOUT_MS / 2)
          return
        }
        this.audio.removeAttribute('src')
        this.audio.load()
        this.fail(MediaError.MEDIA_ERR_NETWORK)
      }
      this.startTimer = setTimeout(check, START_TIMEOUT_MS)
    }
  }

  play() {
    if (!this.audio.getAttribute('src')) return
    this.audio.play().catch((error: DOMException) => {
      // Autoplay refused (no user gesture yet): stay paused, the next tap will start it. Any other
      // failure surfaces through the element's own `error` event.
      if (error.name === 'NotAllowedError') this.audio.dispatchEvent(new Event('pause'))
    })
  }

  pause() {
    this.audio.pause()
  }

  stop() {
    this.clearStartTimer()
    this.stopped = true
    this.generation++
    this.audio.pause()
    this.audio.removeAttribute('src')
    this.audio.load()
  }

  seek(seconds: number) {
    this.audio.currentTime = seconds
  }

  setVolume(percent: number) {
    this.audio.volume = Math.max(0, Math.min(1, percent / 100))
  }

  setMuted(muted: boolean) {
    this.audio.muted = muted
  }

  time() {
    return this.audio.currentTime || 0
  }

  duration() {
    return Number.isFinite(this.audio.duration) ? this.audio.duration : 0
  }
}

// --- IFrame player -------------------------------------------------------------------------------

declare global {
  interface Window {
    YT?: typeof YT
    onYouTubeIframeAPIReady?: () => void
  }
}

let apiPromise: Promise<typeof YT> | null = null
function loadYouTubeApi(): Promise<typeof YT> {
  if (window.YT?.Player) return Promise.resolve(window.YT)
  apiPromise ??= new Promise((resolve, reject) => {
    window.onYouTubeIframeAPIReady = () => resolve(window.YT!)
    const script = document.createElement('script')
    script.src = 'https://www.youtube.com/iframe_api'
    script.async = true
    script.onerror = () => {
      apiPromise = null
      reject(new Error('iframe api failed to load'))
    }
    document.head.appendChild(script)
  })
  return apiPromise
}

export class EmbedEngine implements Engine {
  readonly kind = 'embed' as const
  private player: YT.Player | null = null
  private ready = false
  /** A load that arrived before the player was ready. */
  private pending: { id: string; autoplay: boolean } | null = null
  private volume = 80
  private stopped = true

  constructor(
    private readonly host: HTMLElement,
    private readonly events: EngineEvents,
  ) {}

  private async ensure() {
    if (this.player) return
    const YTApi = await loadYouTubeApi()
    if (this.player) return
    const mount = document.createElement('div')
    this.host.replaceChildren(mount)
    this.player = new YTApi.Player(mount, {
      width: '100%',
      height: '100%',
      host: 'https://www.youtube-nocookie.com',
      playerVars: { autoplay: 0, controls: 0, disablekb: 1, fs: 0, iv_load_policy: 3, playsinline: 1, rel: 0, origin: window.location.origin },
      events: {
        onReady: () => {
          this.ready = true
          this.player?.setVolume(this.volume)
          if (this.pending) {
            const { id, autoplay } = this.pending
            this.pending = null
            this.load(id, autoplay)
          }
        },
        onStateChange: (event) => {
          if (this.stopped) return
          const state = event.data
          if (state === YTApi.PlayerState.PLAYING) this.events.onPlaying('embed')
          else if (state === YTApi.PlayerState.PAUSED) this.events.onPaused('embed')
          else if (state === YTApi.PlayerState.BUFFERING) this.events.onBuffering('embed')
          else if (state === YTApi.PlayerState.ENDED) this.events.onEnded('embed')
        },
        onError: (event) => {
          if (!this.stopped) this.events.onError('embed', event.data)
        },
      },
    })
  }

  load(videoId: string, autoplay: boolean) {
    this.stopped = false
    if (!this.ready || !this.player) {
      this.pending = { id: videoId, autoplay }
      void this.ensure()
      return
    }
    if (autoplay) this.player.loadVideoById(videoId)
    else this.player.cueVideoById(videoId)
  }

  play() {
    this.player?.playVideo()
  }

  pause() {
    this.player?.pauseVideo()
  }

  stop() {
    this.stopped = true
    this.pending = null
    this.player?.stopVideo?.()
  }

  seek(seconds: number) {
    this.player?.seekTo(seconds, true)
  }

  setVolume(percent: number) {
    this.volume = percent
    this.player?.setVolume?.(percent)
  }

  setMuted(muted: boolean) {
    if (muted) this.player?.mute?.()
    else this.player?.unMute?.()
  }

  time() {
    return this.player?.getCurrentTime?.() ?? 0
  }

  duration() {
    return this.player?.getDuration?.() ?? 0
  }
}
