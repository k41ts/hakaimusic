import { useEffect, useMemo, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { formatTime } from '../lib/format.ts'
import { cover } from './Shelf.tsx'
import { Cover } from './Cover.tsx'
import { displayArtist, identify } from '../lib/identity.ts'
import { activeLine, lyricsFor, type Lyrics } from '../lib/lyrics.ts'
import { sleepLabel, sleepTimer, useSleepTimer } from '../lib/sleepTimer.ts'
import type { Track } from '../lib/types.ts'
import { usePlayer, type UpNextMode } from '../state/player.tsx'
import { artistQuery } from '../lib/radio.ts'
import { useSession } from '../state/session.tsx'
import { Icon } from './Icon.tsx'
import { TrackMenu } from './TrackMenu.tsx'

/** What autoplay adds: songs like this one, or more by its artist. Hidden choice when no artist is known. */
function UpNextModeChips({ track }: { track: Track }) {
  const player = usePlayer()
  const artist = artistQuery(track)
  const options: [UpNextMode, string][] = artist
    ? [['similar', 'Similar songs'], ['artist', `More from ${artist}`]]
    : [['similar', 'Similar songs']]
  const selected = artist ? player.upNextMode : 'similar'
  return (
    <div className="chips up-next-modes" role="tablist" aria-label="What plays next">
      {options.map(([mode, label]) => (
        <button key={mode} className="chip" role="tab" aria-selected={selected === mode} onClick={() => player.setUpNextMode(mode)}>
          {label}
        </button>
      ))}
    </div>
  )
}

/** The current song's lyrics; synced sheets follow the song and a tap on a line seeks to it. */
function LyricsPanel({ track }: { track: Track }) {
  const player = usePlayer()
  const [state, setState] = useState<{ id: string; lyrics: Lyrics | null } | null>(null)
  const box = useRef<HTMLOListElement>(null)

  useEffect(() => {
    let live = true
    lyricsFor(track).then((lyrics) => live && setState({ id: track.id, lyrics }))
    return () => {
      live = false
    }
  }, [track])

  const lyrics = state?.id === track.id ? state.lyrics : undefined
  const at = lyrics?.synced ? activeLine(lyrics.lines, player.position * 1000) : -1

  useEffect(() => {
    // Scroll only the panel the lyrics sit in: scrollIntoView would move the page behind it too.
    let scroller: HTMLElement | null = box.current
    while (scroller && !/(auto|scroll)/.test(getComputedStyle(scroller).overflowY)) scroller = scroller.parentElement
    if (!scroller) return
    const calm = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    const line = box.current?.children[at] as HTMLElement | undefined
    // Before the first line, the sheet starts at its top. This also undoes a jump made while the
    // player still reported the previous song's position for a moment after the change.
    if (!line) return void scroller.scrollTo({ top: 0, behavior: calm ? 'auto' : 'smooth' })
    const view = scroller.getBoundingClientRect()
    const rect = line.getBoundingClientRect()
    scroller.scrollBy({ top: rect.top - view.top - view.height / 2 + rect.height / 2, behavior: calm ? 'auto' : 'smooth' })
  }, [at, lyrics])

  if (lyrics === undefined) return <p className="np-empty">Looking for lyrics…</p>
  if (lyrics === null) return <p className="np-empty">No lyrics found for this song.</p>
  return (
    <>
      <ol className={`lyrics${lyrics.synced ? ' is-synced' : ''}`} ref={box}>
        {lyrics.lines.map((line, i) => (
          <li key={i} className={i === at ? 'is-now' : i < at ? 'is-past' : undefined}>
            {lyrics.synced && line.startMs !== null ? (
              <button onClick={() => player.seek(line.startMs! / 1000)}>{line.text}</button>
            ) : (
              line.text
            )}
          </li>
        ))}
      </ol>
      <p className="lyrics-credit">Lyrics from LRCLIB{lyrics.synced ? '' : ', not timed to the song'}.</p>
    </>
  )
}

const clock = new Intl.DateTimeFormat(undefined, { hour: 'numeric', minute: '2-digit' })

/**
 * When each queued song will start by the clock, if the queue plays straight through from here.
 * Stops at the first song whose length is unknown: every time after it would be a guess.
 */
function useStartTimes(lengthsMs: (number | null)[]): (string | null)[] {
  const player = usePlayer()
  const remaining = Math.max(0, player.duration - player.position)
  // Minute resolution is all the clock shows, so recompute only when the minute can change.
  const tick = Math.floor((Date.now() + remaining * 1000) / 30_000)
  return useMemo(() => {
    let at = Date.now() + remaining * 1000
    let known = player.duration > 0
    return lengthsMs.map((ms) => {
      const label = known ? clock.format(at) : null
      if (ms) at += ms
      else known = false
      return label
    })
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [tick, lengthsMs.join(','), player.duration > 0])
}

function Seek({ compact }: { compact?: boolean }) {
  const player = usePlayer()
  const [drag, setDrag] = useState<number | null>(null)
  // Refs, not state: pointerup can arrive before the re-render that would carry the new value.
  const pointerDown = useRef(false)
  const pending = useRef<number | null>(null)
  const commit = () => {
    if (pending.current !== null) player.seek(pending.current)
    pending.current = null
    pointerDown.current = false
    setDrag(null)
  }
  const value = drag ?? player.position
  const max = Math.max(player.duration, 1)
  return (
    <div className={`seek${compact ? ' is-compact' : ''}`}>
      {!compact && <span className="time">{formatTime(value)}</span>}
      <input
        type="range"
        min={0}
        max={max}
        step={1}
        value={Math.min(value, max)}
        aria-label="Seek"
        aria-valuetext={`${formatTime(value)} of ${formatTime(player.duration)}`}
        style={{ ['--fill' as string]: `${(Math.min(value, max) / max) * 100}%` }}
        onPointerDown={() => {
          pointerDown.current = true
        }}
        onChange={(event) => {
          const next = Number(event.target.value)
          if (pointerDown.current) {
            pending.current = next
            setDrag(next)
          } else {
            player.seek(next) // keyboard: every step is a seek
          }
        }}
        onPointerUp={commit}
        onPointerCancel={commit}
        onLostPointerCapture={commit}
      />
      {!compact && <span className="time">{formatTime(player.duration)}</span>}
    </div>
  )
}

function Transport({ large }: { large?: boolean }) {
  const player = usePlayer()
  const size = large ? 28 : 20
  return (
    <div className={`transport${large ? ' is-large' : ''}`}>
      <button
        className={`icon-button ghost${player.shuffle ? ' is-on' : ''}`}
        aria-pressed={player.shuffle}
        aria-label="Shuffle"
        onClick={player.toggleShuffle}
      >
        <Icon name="shuffle" size={size - 2} />
      </button>
      <button className="icon-button ghost" aria-label="Previous" onClick={player.previous}>
        <Icon name="prev" size={size} />
      </button>
      <button className="play-button" aria-label={player.playing ? 'Pause' : 'Play'} onClick={player.toggle} disabled={!player.current}>
        {player.buffering && !player.playing ? <span className="spinner" /> : <Icon name={player.playing ? 'pause' : 'play'} size={size} />}
      </button>
      <button className="icon-button ghost" aria-label="Next" onClick={player.next}>
        <Icon name="next" size={size} />
      </button>
      <button
        className={`icon-button ghost repeat${player.repeat !== 'off' ? ' is-on' : ''}`}
        aria-label={`Repeat: ${player.repeat}`}
        onClick={player.cycleRepeat}
      >
        <Icon name="repeat" size={size - 2} />
        {player.repeat === 'one' && <span className="repeat-one">1</span>}
      </button>
    </div>
  )
}

function Volume() {
  const player = usePlayer()
  const level = player.muted ? 0 : player.volume
  return (
    <div className="volume">
      <button className="icon-button ghost" aria-label={player.muted ? 'Unmute' : 'Mute'} onClick={player.toggleMute}>
        <Icon name={level === 0 ? 'mute' : 'volume'} />
      </button>
      <input
        type="range"
        min={0}
        max={100}
        value={level}
        aria-label="Volume"
        style={{ ['--fill' as string]: `${level}%` }}
        onChange={(event) => player.setVolume(Number(event.target.value))}
      />
    </div>
  )
}

/** Desktop bottom bar; on mobile it collapses to the mini player above the tab bar. */
/**
 * Looks up the next song's lyrics while this one plays, so they are there the moment it starts.
 * One song ahead, a few seconds in: a skip straight away costs nothing.
 */
function usePreloadNextLyrics() {
  const player = usePlayer()
  const next = player.queue[player.index + 1]?.track
  useEffect(() => {
    if (!next) return
    const timer = window.setTimeout(() => void lyricsFor(next), 8000)
    return () => window.clearTimeout(timer)
  }, [next])
}

/** Pauses when the sleep timer runs out: at its time, or as the song it was set on gives way. */
function useRunSleepTimer() {
  const player = usePlayer()
  const timer = useSleepTimer()
  const currentId = player.current?.id
  useEffect(() => {
    if (timer.kind !== 'at') return
    const wait = window.setTimeout(() => {
      if (player.playing) player.toggle()
      sleepTimer.off()
    }, Math.max(0, timer.endsAt - Date.now()))
    return () => window.clearTimeout(wait)
  }, [timer, player])
  useEffect(() => {
    if (timer.kind !== 'endOfSong' || !currentId || currentId === timer.trackId) return
    // The next song has just begun: stop it at its first second rather than let it play.
    if (player.playing) player.toggle()
    player.seek(0)
    sleepTimer.off()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [timer, currentId])
}

/** "Sleep timer" beside the song's ⋯ in Now playing. */
function SleepTimerControl() {
  const player = usePlayer()
  const timer = useSleepTimer()
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    if (timer.kind !== 'at') return
    const tick = window.setInterval(() => setNow(Date.now()), 20_000)
    return () => window.clearInterval(tick)
  }, [timer])
  const label = sleepLabel(timer, now)
  return (
    <label className={`sleep-timer${label ? ' is-on' : ''}`} title="Sleep timer">
      <span className="sleep-timer-text">{label ?? 'Sleep'}</span>
      <select
        aria-label={label ? `Sleep timer: ${label}` : 'Sleep timer'}
        value=""
        onChange={(event) => {
          const choice = event.target.value
          if (choice === 'off') sleepTimer.off()
          else if (choice === 'end' && player.current) sleepTimer.endOfSong(player.current.id)
          else if (choice) sleepTimer.minutes(Number(choice))
        }}
      >
        <option value="" disabled>
          Sleep timer
        </option>
        <option value="15">15 minutes</option>
        <option value="30">30 minutes</option>
        <option value="45">45 minutes</option>
        <option value="60">1 hour</option>
        <option value="end">End of this song</option>
        {label && <option value="off">Turn off</option>}
      </select>
    </label>
  )
}

export function PlayerBar() {
  usePreloadNextLyrics()
  useRunSleepTimer()
  const player = usePlayer()
  const track = player.current
  if (!track) return <footer className="player-bar is-empty" />
  const identity = identify(track)
  return (
    <footer className="player-bar">
      <div className="pb-now" onClick={() => player.setExpanded(true)}>
        <Cover track={track} className="pb-art" lazy={false} />
        <div className="pb-text">
          <span className="pb-title">{identity.cleanTitle}</span>
          <span className="pb-sub">{displayArtist(track)}</span>
        </div>
      </div>
      <div className="pb-center">
        <Transport />
        <Seek />
      </div>
      <div className="pb-right">
        <button
          className={`icon-button ghost pb-expand${player.expanded ? ' is-on' : ''}`}
          aria-label={player.expanded ? 'Close now playing' : 'Open now playing'}
          aria-pressed={player.expanded}
          onClick={() => player.setExpanded(!player.expanded)}
        >
          <Icon name={player.expanded ? 'down' : 'up'} />
        </button>
        <Volume />
      </div>
      <div className="pb-mobile">
        <button className="play-button small" aria-label={player.playing ? 'Pause' : 'Play'} onClick={player.toggle}>
          <Icon name={player.playing ? 'pause' : 'play'} size={20} />
        </button>
        <button className="icon-button ghost" aria-label="Next" onClick={player.next}>
          <Icon name="next" />
        </button>
      </div>
      <div className="pb-progress" style={{ width: `${(player.position / Math.max(player.duration, 1)) * 100}%` }} />
    </footer>
  )
}

/**
 * Hosts the YouTube player. Desktop: the right-hand column. Mobile: a full-screen sheet.
 * The element is never unmounted, so the iframe is never reloaded by a layout change.
 */
export function NowPlaying() {
  const player = usePlayer()
  const session = useSession()
  const { panel: tab, setPanel: setTab } = player
  const track = player.current
  const identity = track ? identify(track) : null
  const upcoming = player.queue.slice(player.index + 1)
  const startTimes = useStartTimes(upcoming.map((item) => item.track.durationMs))
  const { expanded, setExpanded } = player
  const side = useRef<HTMLDivElement>(null)

  // The tabs share one scrolling column: a new song or another tab starts at its top, not where
  // the last song's lyrics had scrolled to.
  useEffect(() => {
    side.current?.scrollTo({ top: 0 })
  }, [track?.id, tab])

  useEffect(() => {
    if (!expanded) return
    const onKey = (event: KeyboardEvent) => event.key === 'Escape' && setExpanded(false)
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [expanded, setExpanded])

  return (
    <aside
      className={`now-playing${expanded ? ' is-expanded' : ''}${track ? '' : ' is-idle'}`}
      aria-label="Now playing"
      aria-hidden={!expanded || undefined}
      inert={!expanded || undefined}
    >
      {track && (
        <div className="np-backdrop" aria-hidden>
          <img key={track.id} src={cover(track)} alt="" referrerPolicy="no-referrer" />
        </div>
      )}
      <div className="np-stage">
      <div className="np-top">
        <button className="icon-button ghost np-collapse" aria-label="Close now playing" onClick={() => player.setExpanded(false)}>
          <Icon name="down" size={26} />
        </button>
        <span className="np-label">Now playing</span>
        {track && player.engine === 'embed' && (
          <span className="np-engine" title="This song is playing through YouTube's player, which can show ads">
            YouTube player
          </span>
        )}
      </div>

      <div className="np-video">
        {/* Host for the opt-in YouTube fallback only; songs normally play as plain audio. The cover sits on top, like the app. */}
        <div className="np-video-host" ref={player.attachHost} aria-hidden />
        {track ? (
          <Cover track={track} size="large" className="np-cover" lazy={false} />
        ) : (
          <div className="np-video-empty">Pick a song to start.</div>
        )}
      </div>

      {track && identity && (
        <>
          <div className="np-meta">
            <div className="np-titles">
              <h2 className="np-title">{identity.cleanTitle}</h2>
              {track.channelId ? (
                <Link className="np-artist" to={`/channel/${track.channelId}`} onClick={() => player.setExpanded(false)}>
                  {displayArtist(track)}
                </Link>
              ) : (
                <span className="np-artist">{displayArtist(track)}</span>
              )}
            </div>
            <SleepTimerControl />
            <TrackMenu track={track} />
          </div>
          <div className="np-controls">
            <Seek />
            <Transport large />
          </div>
        </>
      )}
      </div>

      <div className="np-side" ref={side}>
      <div className="np-tabs" role="tablist">
        <button role="tab" aria-selected={tab === 'up-next'} onClick={() => setTab('up-next')}>
          Up next{upcoming.length > 0 && <span className="tab-count num">{upcoming.length}</span>}
        </button>
        <button role="tab" aria-selected={tab === 'lyrics'} onClick={() => setTab('lyrics')}>
          Lyrics
        </button>
        <button role="tab" aria-selected={tab === 'about'} onClick={() => setTab('about')}>
          Autoplay
        </button>
      </div>

      {tab === 'lyrics' ? (
        track ? <LyricsPanel track={track} /> : <p className="np-empty">Play a song to see its lyrics.</p>
      ) : tab === 'up-next' ? (
        <>
        {player.autoplay && track && <UpNextModeChips track={track} />}
        {upcoming.length === 0 ? (
          <p className="np-empty">
            {!player.autoplay
              ? 'Nothing queued.'
              : player.upNextMode === 'artist'
                ? 'More by this artist is on its way.'
                : 'Similar songs are on their way.'}
          </p>
        ) : (
          <ol className="queue">
            {upcoming.map((item, offset) => {
              const at = player.index + 1 + offset
              const starts = startTimes[offset]
              return (
                <li key={item.key} className={item.auto ? 'is-auto' : undefined}>
                  <button className="queue-main" onClick={() => player.jumpTo(at)}>
                    <Cover track={item.track} className="queue-art" />
                    <span className="queue-text">
                      <span className="queue-title">{identify(item.track).cleanTitle}</span>
                      <span className="queue-sub">{displayArtist(item.track)}{item.auto ? ', picked for you' : ''}</span>
                    </span>
                    <span className="queue-at num" title="Starts at">{starts ?? '—'}</span>
                  </button>
                  <button className="icon-button ghost" aria-label="Remove from queue" onClick={() => player.removeAt(at)}>
                    <Icon name="close" size={16} />
                  </button>
                </li>
              )
            })}
          </ol>
        )}
        </>
      ) : (
        <div className="np-about">
          <label className="switch">
            <input type="checkbox" checked={player.autoplay} onChange={(e) => player.setAutoplay(e.target.checked)} />
            <span>Keep playing when the queue runs out</span>
          </label>
          <p>
            {session.user
              ? 'Picks lean toward artists you finish songs by, and skip anything you marked “Not interested”.'
              : 'Sign in and picks will lean toward what you actually listen to.'}
          </p>
          <label className="switch">
            <input type="checkbox" checked={player.allowEmbed} onChange={(e) => player.setAllowEmbed(e.target.checked)} />
            <span>Use the YouTube player when a song won't stream</span>
          </label>
          <p>
            Songs normally play as plain audio, with no ads. With this on, a song that can't stream plays through
            YouTube's own player instead, which can show ads. Off, that song is skipped.
          </p>
        </div>
      )}
      </div>
    </aside>
  )
}
