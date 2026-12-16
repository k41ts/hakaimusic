/**
 * Playback for the web app: a queue, driven through one of two engines (see engines.ts).
 *
 * Direct audio is the default and the only engine that runs unless the user opts in to the
 * YouTube player fallback, because the embed is where ads come from. When direct audio fails for a
 * track it is retried once, then another upload of the same song is tried, then (only if allowed)
 * the embed, and otherwise the track is skipped with a message.
 *
 * Listening is accumulated the way MediaControllerPlaybackController does it: wall-clock while
 * actually playing, closed out when the track changes or ends, so a paused track at 3:00 is not
 * three minutes of listening and a seek does not reset it.
 */
import { prefetchSource, warmSources } from '../lib/sources.ts'
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { api } from '../lib/api.ts'
import { displayArtist, identify } from '../lib/identity.ts'
import { buildProfile, rank } from '../lib/recommend.ts'
import { coverUrl } from '../components/Cover.tsx'
import { artistQuery, isSong, looseTitle, sameArtist } from '../lib/radio.ts'
import type { Track } from '../lib/types.ts'
import { holdMediaKeys } from '../lib/silentKeepalive.ts'
import { AudioEngine, EmbedEngine, NO_SOURCE, type Engine, type EngineEvents, type EngineKind } from './engines.ts'
import { useSession } from './session.tsx'
import { toast } from './toast.tsx'

/** How many songs autoplay keeps queued after the current one. */
const AUTOPLAY_AHEAD = 10

export type Repeat = 'off' | 'all' | 'one'

function shuffled<T>(items: T[]): T[] {
  const out = [...items]
  for (let i = out.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1))
    ;[out[i], out[j]] = [out[j], out[i]]
  }
  return out
}

export interface QueueItem {
  track: Track
  /** Stable per entry, so the same song queued twice is two rows. */
  key: string
  /** Added by autoplay rather than by the user. */
  auto?: boolean
}

interface PlayerState {
  queue: QueueItem[]
  index: number
  current: Track | null
  playing: boolean
  buffering: boolean
  position: number
  duration: number
  volume: number
  muted: boolean
  repeat: Repeat
  shuffle: boolean
  autoplay: boolean
  /** What autoplay adds: songs like this one, or more by this song's artist. */
  upNextMode: UpNextMode
  expanded: boolean
  /** Which engine is playing the current track. */
  engine: EngineKind
  /** Whether the YouTube player may be used when direct audio fails (it can show ads). */
  allowEmbed: boolean
  playTracks: (tracks: Track[], startIndex?: number) => void
  /** Plays one song and lets the queue continue with its artist and related songs. */
  playRadio: (track: Track) => void
  playNext: (track: Track) => void
  addToQueue: (tracks: Track[]) => void
  removeAt: (index: number) => void
  jumpTo: (index: number) => void
  toggle: () => void
  next: () => void
  previous: () => void
  seek: (seconds: number) => void
  setVolume: (volume: number) => void
  toggleMute: () => void
  cycleRepeat: () => void
  toggleShuffle: () => void
  setAutoplay: (on: boolean) => void
  /** Switches what autoplay adds, swapping the songs it added that have not played yet. */
  setUpNextMode: (mode: UpNextMode) => void
  setAllowEmbed: (on: boolean) => void
  setExpanded: (on: boolean) => void
  /** Which side panel Now playing shows. */
  panel: Panel
  /** Opens Now playing on `panel`, or closes it when that panel is already showing. */
  togglePanel: (panel: Panel) => void
  setPanel: (panel: Panel) => void
  /** Called once by the panel that hosts the (hidden) embed player. */
  attachHost: (element: HTMLElement | null) => void
}

export type Panel = 'up-next' | 'lyrics' | 'about'

const PlayerContext = createContext<PlayerState | null>(null)
const STORAGE_KEY = 'hakai.queue.v1'
const EMBED_KEY = 'hakai.allowEmbed'
const UP_NEXT_KEY = 'hakai.upNextMode'

export type UpNextMode = 'similar' | 'artist'
const MAX_FAILURES_IN_ROW = 3
/** Sources are already raced inside one lookup; one more lookup is enough before falling back. */
const MAX_SOURCE_RETRIES = 1
/** After streaming fails, how long later songs go straight to the YouTube player. */
const PREFER_EMBED_MS = 10 * 60 * 1000

const newKey = () => Math.random().toString(36).slice(2, 10)
const wrap = (tracks: Track[], auto = false): QueueItem[] => tracks.map((track) => ({ track, key: newKey(), auto }))

interface Saved {
  tracks: Track[]
  index: number
  volume?: number
  /** Positions autoplay added, so they still read "picked for you" after a reload. */
  auto?: number[]
  /** The radio's seed, so autoplay keeps following the song the user picked. */
  seed?: Track | null
}

function restore(): { queue: QueueItem[]; index: number; volume: number; seed: Track | null } {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return { queue: [], index: -1, volume: 80, seed: null }
    const saved = JSON.parse(raw) as Saved
    const auto = new Set(saved.auto ?? [])
    const queue = (saved.tracks ?? []).map((track, i) => wrap([track], auto.has(i))[0])
    return { queue, index: Math.min(saved.index ?? -1, queue.length - 1), volume: saved.volume ?? 80, seed: saved.seed ?? null }
  } catch {
    return { queue: [], index: -1, volume: 80, seed: null }
  }
}

export function PlayerProvider({ children }: { children: ReactNode }) {
  const session = useSession()
  const initial = useMemo(restore, [])
  const [queue, setQueue] = useState<QueueItem[]>(initial.queue)
  const [index, setIndex] = useState(initial.index)
  const [playing, setPlaying] = useState(false)
  const [buffering, setBuffering] = useState(false)
  const [position, setPosition] = useState(0)
  const [duration, setDuration] = useState(0)
  const [volume, setVolumeState] = useState(initial.volume)
  const [muted, setMuted] = useState(false)
  const [repeat, setRepeat] = useState<Repeat>('off')
  const [shuffle, setShuffle] = useState(false)
  // Shuffle reorders what is still to come, so Up next shows the real order. These are the keys of
  // the songs in the order they had before, to put them back when shuffle goes off.
  const unshuffled = useRef<string[]>([])
  const [autoplay, setAutoplay] = useState(true)
  const [upNextMode, setUpNextModeState] = useState<UpNextMode>(() =>
    localStorage.getItem(UP_NEXT_KEY) === 'artist' ? 'artist' : 'similar',
  )
  /** Bumped on every change of mode, so picks fetched for the old mode are dropped. */
  const modeGeneration = useRef(0)
  /** Wakes autoplay again when picks for an old mode were dropped. */
  const [modeRefill, setModeRefill] = useState(0)
  const [expanded, setExpanded] = useState(false)
  const [panel, setPanel] = useState<Panel>('up-next')
  const [engine, setEngine] = useState<EngineKind>('audio')
  const [allowEmbed, setAllowEmbedState] = useState(() => localStorage.getItem(EMBED_KEY) !== '0')

  const current = index >= 0 && index < queue.length ? queue[index].track : null

  // Latest values for callbacks the engines hold on to.
  const live = useRef({ queue, index, repeat, shuffle, current, session, allowEmbed, volume, muted })
  live.current = { queue, index, repeat, shuffle, current, session, allowEmbed, volume, muted }

  const host = useRef<HTMLElement | null>(null)
  const audio = useRef<AudioEngine | null>(null)
  const embed = useRef<EmbedEngine | null>(null)
  const active = useRef<EngineKind>('audio')
  /** The id the active engine has loaded, or null when nothing is loaded yet. */
  const loadedId = useRef<string | null>(null)
  /** A song was asked to play and has not started yet: its position is 0 until it does. */
  const starting = useRef(false)
  /** Whether loading the current item should start playback (false right after a page reload). */
  const shouldPlay = useRef(false)
  const audioRetries = useRef(0)
  /** Tracks whose direct audio failed and that the user allowed to play through the embed. */
  const embedOnly = useRef(new Set<string>())
  /** Until when streaming is presumed down, so songs skip the wait and use the YouTube player. */
  const preferEmbedUntil = useRef(0)
  /** When streamed audio last started, so one bad upload is not taken for streaming being down. */
  const audioPlayedAt = useRef(0)
  const alternativesTried = useRef(new Set<string>())
  const failuresInRow = useRef(0)
  const extending = useRef(false)
  /** The song a radio started from: autoplay keeps following its artist. */
  const radioSeed = useRef<Track | null>(initial.seed)

  // --- Listening log -----------------------------------------------------------------------------
  const listening = useRef<{ track: Track; startedAt: number; playedMs: number; since: number | null } | null>(null)

  const flushListening = useCallback((completed: boolean) => {
    const entry = listening.current
    if (!entry) return
    if (entry.since !== null) entry.playedMs += Date.now() - entry.since
    listening.current = null
    live.current.session.recordListening(entry.track, entry.startedAt, entry.playedMs, completed)
  }, [])

  const markPlaying = useCallback((isPlaying: boolean) => {
    const entry = listening.current
    if (!entry) return
    if (isPlaying && entry.since === null) entry.since = Date.now()
    if (!isPlaying && entry.since !== null) {
      entry.playedMs += Date.now() - entry.since
      entry.since = null
    }
  }, [])

  // --- Engines -----------------------------------------------------------------------------------
  const handlers = useRef<EngineEvents | null>(null)
  const events: EngineEvents = useMemo(
    () => ({
      onPlaying: (kind) => handlers.current?.onPlaying(kind),
      onPaused: (kind) => handlers.current?.onPaused(kind),
      onBuffering: (kind) => handlers.current?.onBuffering(kind),
      onEnded: (kind) => handlers.current?.onEnded(kind),
      onError: (kind, code) => handlers.current?.onError(kind, code),
    }),
    [],
  )

  const getEngine = useCallback(
    (kind: EngineKind): Engine | null => {
      if (kind === 'audio') {
        if (!audio.current) {
          audio.current = new AudioEngine(events)
          audio.current.setVolume(live.current.volume)
          audio.current.setMuted(live.current.muted)
        }
        return audio.current
      }
      if (!embed.current && host.current) {
        embed.current = new EmbedEngine(host.current, events)
        embed.current.setVolume(live.current.volume)
      }
      return embed.current
    },
    [events],
  )

  const activeEngine = () => getEngine(active.current)

  /** Loads [track] on the engine it should use, silencing the other one. */
  const loadTrack = useCallback(
    (track: Track, play: boolean) => {
      const useEmbed = embedOnly.current.has(track.id) || preferEmbedUntil.current > Date.now()
      const kind: EngineKind = useEmbed && live.current.allowEmbed && host.current ? 'embed' : 'audio'
      const other = kind === 'audio' ? embed.current : audio.current
      other?.stop()
      active.current = kind
      setEngine(kind)
      audioRetries.current = 0
      loadedId.current = track.id
      starting.current = play
      setPosition(0)
      setDuration((track.durationMs ?? 0) / 1000)
      if (play) setBuffering(true)
      getEngine(kind)?.load(track.id, play)
    },
    [getEngine],
  )

  // --- Queue movement ----------------------------------------------------------------------------
  const advance = useCallback(
    (direction: 1 | -1, fromEnd: boolean) => {
      const { queue: q, index: i, repeat: r } = live.current
      if (q.length === 0) return
      if (fromEnd && r === 'one') {
        const engineNow = getEngine(active.current)
        engineNow?.seek(0)
        engineNow?.play()
        return
      }
      let next = i + direction
      if (next >= q.length) {
        if (r === 'all') next = 0
        else {
          setPlaying(false)
          return
        }
      }
      if (next < 0) next = 0
      shouldPlay.current = true
      if (next === i) {
        // Same slot (Previous on the first track, repeat-all over one track): the index does not
        // change, so nothing would reload. Restart in place instead.
        const engineNow = getEngine(active.current)
        engineNow?.seek(0)
        engineNow?.play()
        return
      }
      setIndex(next)
    },
    [getEngine],
  )

  /** Another upload of the same song, swapped into the current slot. */
  const tryAlternative = useCallback(async (track: Track) => {
    if (alternativesTried.current.has(track.id)) return false
    alternativesTried.current.add(track.id)
    const identity = identify(track)
    try {
      const page = await api.search(`${identity.displayArtist ?? displayArtist(track)} ${identity.cleanTitle}`, 'songs')
      const alternative = page.results
        .flatMap((r) => (r.kind === 'track' ? [r.track] : []))
        .find((t) => t.id !== track.id && !alternativesTried.current.has(t.id) && identify(t).songKey === identity.songKey)
      if (!alternative) return false
      const at = live.current.index
      if (live.current.current?.id !== track.id) return false
      shouldPlay.current = true
      setQueue((q) => q.map((item, i) => (i === at ? { ...item, track: alternative } : item)))
      return true
    } catch {
      return false
    }
  }, [])

  const skipWithMessage = useCallback(
    (track: Track) => {
      setBuffering(false)
      setPlaying(false)
      // Several songs in a row failing means streaming itself is down, not this upload: stop
      // instead of walking the whole queue (and autoplay's endless tail) through the proxy.
      failuresInRow.current += 1
      if (failuresInRow.current >= MAX_FAILURES_IN_ROW) {
        failuresInRow.current = 0
        toast("Songs aren't streaming right now. Try again in a bit.")
        return
      }
      toast(`Couldn't play “${identify(track).cleanTitle}” — skipping`)
      setTimeout(() => {
        if (live.current.current?.id === track.id) advance(1, false)
      }, 900)
    },
    [advance],
  )

  handlers.current = {
    onPlaying: (kind) => {
      if (kind !== active.current) return
      starting.current = false
      failuresInRow.current = 0
      // Look the next song's stream up now, so Next starts it without waiting on the lookup.
      const { queue: q, index: i } = live.current
      const upcoming = q[i + 1]?.track
      if (kind === 'audio' && upcoming) prefetchSource(upcoming.id)
      if (kind === 'audio') audioPlayedAt.current = Date.now()
      setPlaying(true)
      setBuffering(false)
      const d = activeEngine()?.duration()
      if (d) setDuration(d)
      const track = live.current.current
      if (track && listening.current?.track.id !== track.id) {
        flushListening(false)
        listening.current = { track, startedAt: Date.now(), playedMs: 0, since: null }
      }
      markPlaying(true)
    },
    onPaused: (kind) => {
      if (kind !== active.current) return
      setPlaying(false)
      setBuffering(false)
      markPlaying(false)
    },
    onBuffering: (kind) => {
      if (kind === active.current) setBuffering(true)
    },
    onEnded: (kind) => {
      if (kind !== active.current) return
      markPlaying(false)
      flushListening(true)
      advance(1, true)
    },
    onError: async (kind, code) => {
      if (kind !== active.current) return
      const track = live.current.current
      if (!track) return
      markPlaying(false)
      if (kind === 'audio') {
        // Try the next source (another Invidious instance, or Invidious after our own stream)
        // before giving up on this upload. No source at all means there is nothing to retry.
        if (code !== NO_SOURCE && audioRetries.current < MAX_SOURCE_RETRIES) {
          audioRetries.current += 1
          audio.current?.reload(track.id)
          return
        }
        // Streaming is down rather than this upload broken: the YouTube player plays the same
        // upload, and later songs go to it directly instead of waiting through the same failure.
        if (live.current.allowEmbed && host.current) {
          embedOnly.current.add(track.id)
          // Only when streaming has not worked lately: a song that streamed a minute ago says the
          // service is up and this upload is the problem, so the next song tries streaming again.
          if (Date.now() - audioPlayedAt.current > PREFER_EMBED_MS) {
            if (preferEmbedUntil.current <= Date.now()) toast("Streaming is slow right now, so songs play through YouTube's player (it may show ads)")
            preferEmbedUntil.current = Date.now() + PREFER_EMBED_MS
          }
          loadTrack(track, true)
          return
        }
        if (await tryAlternative(track)) {
          toast('That upload would not play — playing another upload of it')
          return
        }
        skipWithMessage(track)
        return
      }
      // Embed: 100 = removed/private, 101/150 = embedding disabled.
      if ((code === 100 || code === 101 || code === 150) && (await tryAlternative(track))) return
      skipWithMessage(track)
    },
  }

  const attachHost = useCallback((element: HTMLElement | null) => {
    host.current = element
  }, [])

  // The instance list is fetched while the page opens, not after the first tap on Play.
  useEffect(() => warmSources(), [])

  // Load whatever the queue points at. After a page reload nothing loads until the first play,
  // so opening the site costs no audio bandwidth; only the stream address is looked up ahead.
  useEffect(() => {
    if (!current) return
    if (loadedId.current === current.id) return
    flushListening(false)
    if (!shouldPlay.current) {
      setDuration((current.durationMs ?? 0) / 1000)
      prefetchSource(current.id)
      return
    }
    loadTrack(current, true)
  }, [current, flushListening, loadTrack])

  // Position ticks only while playing; the lock screen gets the same position.
  useEffect(() => {
    if (!playing) return
    const timer = setInterval(() => {
      const e = getEngine(active.current)
      // Until the new song starts, the engine may still report the last one's position.
      if (!e || starting.current) return
      const t = e.time()
      const d = e.duration()
      setPosition(t)
      if (d) setDuration(d)
      if ('mediaSession' in navigator && d > 0 && t <= d) {
        try {
          navigator.mediaSession.setPositionState({ duration: d, position: t, playbackRate: 1 })
        } catch {
          /* older browsers */
        }
      }
    }, 500)
    return () => clearInterval(timer)
  }, [playing, getEngine])

  // Close the listening entry once, when the page is really going away — not on every tab switch,
  // which would split one listen into several partial events in the log Android reads too. The
  // write lands in Firestore's IndexedDB queue and goes up on the next load if the page dies first.
  useEffect(() => {
    const onPageHide = () => {
      markPlaying(false)
      flushListening(false)
    }
    window.addEventListener('pagehide', onPageHide)
    return () => window.removeEventListener('pagehide', onPageHide)
  }, [flushListening, markPlaying])

  useEffect(() => {
    const timer = setTimeout(() => {
      const kept = queue.slice(0, 200)
      const saved: Saved = {
        tracks: kept.map((q) => q.track),
        index,
        volume,
        auto: kept.flatMap((q, i) => (q.auto ? [i] : [])),
        seed: radioSeed.current,
      }
      localStorage.setItem(STORAGE_KEY, JSON.stringify(saved))
    }, 300)
    return () => clearTimeout(timer)
  }, [queue, index, volume])

  // Autoplay: keep about ten songs ahead in Up next, topped up from the radio as they are played.
  // "similar" fills it with YouTube's related songs by other artists, "artist" with more by the
  // artist of the song the user picked. Each falls back to the other rather than letting music stop.
  useEffect(() => {
    if (!autoplay || !current || repeat !== 'off' || extending.current) return
    if (queue.length - 1 - index >= AUTOPLAY_AHEAD) return
    extending.current = true
    const generation = modeGeneration.current
    const mode = upNextMode
    // Around the song playing now: its artist, and songs like it by others. The mode keeps the
    // tail from drifting, which the radio's first song used to do.
    const seed = current
    const name = artistQuery(seed)
    // One search finds the hits, the second the album tracks; together they cover more than one song.
    const findByArtist = (q: string) =>
      api
        .search(q, 'songs')
        .then((page) => page.results.flatMap((r) => (r.kind === 'track' && sameArtist(seed, r.track) ? [r.track] : [])))
        .catch(() => [] as Track[])
    const byArtist = name
      ? Promise.all([findByArtist(name), findByArtist(`${name} official audio`)]).then(([a, b]) => [...a, ...b])
      : Promise.resolve([] as Track[])
    Promise.all([api.related(current.id).then((r) => r.tracks), byArtist])
      .then(([related, artistSongs]) => {
        if (generation !== modeGeneration.current) return
        const { session: s, queue: q } = live.current
        const profile = buildProfile(s.events, s.notInterested)
        const exclude = new Set(q.map((item) => item.track.id))
        const played = new Set(q.map((item) => looseTitle(item.track)))
        const fresh = (t: Track) => isSong(t) && !played.has(looseTitle(t))
        const own = rank(artistSongs.filter(fresh), profile, { exclude, perArtist: 50, limit: 15, novelOnly: false })
        const others = rank(
          related.filter((t) => fresh(t) && !(name && sameArtist(seed, t))),
          profile,
          { exclude, perArtist: 3, limit: 15, novelOnly: false },
        )
        const picks = mode === 'artist' ? (own.length ? own : others) : others.length ? others : own
        if (picks.length) setQueue((items) => [...items, ...wrap(picks, true)])
      })
      .catch(() => undefined)
      .finally(() => {
        extending.current = false
        // A change of mode while this was in flight emptied the tail: fill it again for the new one.
        if (generation !== modeGeneration.current) setModeRefill((n) => n + 1)
      })
  }, [autoplay, current, index, queue.length, repeat, upNextMode, modeRefill])

  // --- Media Session: lock screen / headset controls -------------------------------------------
  useEffect(() => {
    if (!('mediaSession' in navigator) || !current) return
    navigator.mediaSession.metadata = new MediaMetadata({
      title: identify(current).cleanTitle,
      artist: displayArtist(current),
      album: 'HakaiMusic',
      artwork: [{ src: coverUrl(current, 'large'), type: 'image/jpeg' }],
    })
  }, [current])

  const actions = useMemo(
    () => ({
      toggle: () => {
        const track = live.current.current
        if (!track) return
        if (loadedId.current !== track.id) {
          shouldPlay.current = true
          loadTrack(track, true)
          return
        }
        const e = getEngine(active.current)
        if (playing) e?.pause()
        else {
          shouldPlay.current = true
          e?.play()
        }
      },
      next: () => {
        flushListening(false)
        advance(1, false)
      },
      previous: () => {
        // Like the Android app: past 3 s, restart; otherwise go back.
        const e = getEngine(active.current)
        if ((e?.time() ?? 0) > 3) e?.seek(0)
        else {
          flushListening(false)
          advance(-1, false)
        }
      },
      seek: (seconds: number) => {
        getEngine(active.current)?.seek(seconds)
        setPosition(seconds)
      },
    }),
    [advance, flushListening, getEngine, loadTrack, playing],
  )

  useEffect(() => {
    if (!('mediaSession' in navigator)) return
    const handlers: [MediaSessionAction, MediaSessionActionHandler][] = [
      ['play', () => actions.toggle()],
      ['pause', () => actions.toggle()],
      ['nexttrack', () => actions.next()],
      ['previoustrack', () => actions.previous()],
      ['seekto', (details) => details.seekTime !== undefined && actions.seek(details.seekTime)],
    ]
    for (const [action, handler] of handlers) {
      try {
        navigator.mediaSession.setActionHandler(action, handler)
      } catch {
        /* unsupported action */
      }
    }
    navigator.mediaSession.playbackState = playing ? 'playing' : 'paused'
  }, [actions, playing])

  // While the embed plays, a silent clip here keeps the media keys coming to the handlers above.
  useEffect(() => holdMediaKeys(engine === 'embed' && playing), [engine, playing])

  // Keyboard: space to play/pause, shift+arrows to skip, unless typing.
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement
      if (target.closest('input, textarea, [contenteditable="true"]')) return
      if (event.code === 'Space' && !target.closest('button, a')) {
        event.preventDefault()
        actions.toggle()
      } else if (event.code === 'ArrowRight' && event.shiftKey) actions.next()
      else if (event.code === 'ArrowLeft' && event.shiftKey) actions.previous()
      else if (event.key === 'Escape') setExpanded(false)
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [actions])

  const value: PlayerState = {
    queue,
    index,
    current,
    playing,
    buffering,
    position,
    duration,
    volume,
    muted,
    repeat,
    shuffle,
    autoplay,
    upNextMode,
    expanded,
    engine,
    allowEmbed,
    ...actions,
    playTracks: (tracks, startIndex = 0) => {
      if (tracks.length === 0) return
      flushListening(false)
      shouldPlay.current = true
      loadedId.current = null
      radioSeed.current = null
      const items = wrap(tracks)
      const start = Math.max(0, Math.min(startIndex, tracks.length - 1))
      if (live.current.shuffle) {
        // The chosen song first, the rest in a new order.
        unshuffled.current = items.map((item) => item.key)
        setQueue([items[start], ...shuffled(items.filter((_, at) => at !== start))])
        setIndex(0)
      } else {
        setQueue(items)
        setIndex(start)
      }
    },
    playRadio: (track) => {
      flushListening(false)
      shouldPlay.current = true
      loadedId.current = null
      radioSeed.current = track
      setQueue(wrap([track]))
      setIndex(0)
    },
    playNext: (track) => {
      setQueue((q) => {
        if (q.length === 0) {
          shouldPlay.current = true
          setIndex(0)
          return wrap([track])
        }
        const copy = [...q]
        copy.splice(index + 1, 0, ...wrap([track]))
        return copy
      })
      toast('Playing next')
    },
    addToQueue: (tracks) => {
      setQueue((q) => {
        if (q.length === 0) {
          shouldPlay.current = true
          setIndex(0)
        }
        // User-added tracks go before the autoplay tail, the way Spotify does it.
        const firstAuto = q.findIndex((item, i) => i > index && item.auto)
        if (firstAuto === -1) return [...q, ...wrap(tracks)]
        return [...q.slice(0, firstAuto), ...wrap(tracks), ...q.slice(firstAuto)]
      })
      toast(tracks.length === 1 ? 'Added to queue' : `Added ${tracks.length} to queue`)
    },
    removeAt: (at) => {
      if (at === index) return
      setQueue((q) => q.filter((_, i) => i !== at))
      if (at < index) setIndex((i) => i - 1)
    },
    jumpTo: (at) => {
      flushListening(false)
      shouldPlay.current = true
      setIndex(at)
    },
    setVolume: (v) => {
      setVolumeState(v)
      audio.current?.setVolume(v)
      embed.current?.setVolume(v)
      if (v > 0 && muted) {
        audio.current?.setMuted(false)
        embed.current?.setMuted(false)
        setMuted(false)
      }
    },
    toggleMute: () => {
      audio.current?.setMuted(!muted)
      embed.current?.setMuted(!muted)
      setMuted(!muted)
    },
    cycleRepeat: () => setRepeat((r) => (r === 'off' ? 'all' : r === 'all' ? 'one' : 'off')),
    toggleShuffle: () => {
      const { queue: q, index: i, shuffle: on } = live.current
      const played = q.slice(0, i + 1)
      const upcoming = q.slice(i + 1)
      if (!on) {
        unshuffled.current = q.map((item) => item.key)
        setQueue([...played, ...shuffled(upcoming)])
      } else {
        const rank = new Map(unshuffled.current.map((key, at) => [key, at]))
        // Songs added while shuffled keep their place after the ones that were there before.
        const before = (item: QueueItem) => rank.get(item.key) ?? Infinity
        setQueue([...played, ...upcoming.map((item, at) => ({ item, at })).sort((a, b) => before(a.item) - before(b.item) || a.at - b.at).map(({ item }) => item)])
      }
      setShuffle(!on)
    },
    setAutoplay,
    setUpNextMode: (mode) => {
      if (mode === upNextMode) return
      localStorage.setItem(UP_NEXT_KEY, mode)
      modeGeneration.current += 1
      setUpNextModeState(mode)
      // The songs autoplay added and nobody has heard yet make way; the user's own stay.
      setQueue((q) => q.filter((item, at) => at <= index || !item.auto))
    },
    setAllowEmbed: (on) => {
      localStorage.setItem(EMBED_KEY, on ? '1' : '0')
      setAllowEmbedState(on)
    },
    setExpanded,
    panel,
    setPanel,
    togglePanel: (next) => {
      if (expanded && panel === next) return setExpanded(false)
      setPanel(next)
      setExpanded(true)
    },
    attachHost,
  }

  return <PlayerContext.Provider value={value}>{children}</PlayerContext.Provider>
}

export function usePlayer(): PlayerState {
  const state = useContext(PlayerContext)
  if (!state) throw new Error('usePlayer outside PlayerProvider')
  return state
}
