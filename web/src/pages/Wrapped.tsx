import { useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { Cover, coverUrl } from '../components/Cover.tsx'
import { Icon } from '../components/Icon.tsx'
import { artistChannel, displayArtist, identify } from '../lib/identity.ts'
import { artistPhoto } from '../lib/artistPhoto.ts'
import { loadListening } from '../lib/library.ts'
import type { ListeningEvent } from '../lib/recommend.ts'
import { listenerKind, rangeOf, wrap, type Period, type TopArtist, type Wrapped } from '../lib/wrapped.ts'
import { usePlayer } from '../state/player.tsx'
import { useSession } from '../state/session.tsx'

const PERIODS: { id: Period; tab: string; noun: string }[] = [
  { id: 'day', tab: 'Today', noun: 'day' },
  { id: 'week', tab: 'This week', noun: 'week' },
  { id: 'month', tab: 'This month', noun: 'month' },
  { id: 'year', tab: 'This year', noun: 'year' },
]

/** How far back "new artist" looks for day, week and month: a season. */
const NEW_ARTIST_LOOKBACK = 90 * 86_400_000

const whole = new Intl.NumberFormat('en', { maximumFractionDigits: 0 })
const minutesText = (minutes: number) => (minutes < 1 && minutes > 0 ? '<1' : whole.format(minutes))

function rangeLabel(period: Period, start: number, end: number, offset: number): string {
  const first = new Date(start)
  const last = new Date(end - 1)
  if (period === 'day') return first.toLocaleDateString('en', { weekday: 'short', day: 'numeric', month: 'short', year: offset < -300 ? 'numeric' : undefined })
  if (period === 'week') {
    const sameMonth = first.getMonth() === last.getMonth()
    return `${first.toLocaleDateString('en', { day: 'numeric', month: sameMonth ? undefined : 'short' })} – ${last.toLocaleDateString('en', { day: 'numeric', month: 'short', year: 'numeric' })}`
  }
  if (period === 'month') return first.toLocaleDateString('en', { month: 'long', year: 'numeric' })
  return String(first.getFullYear())
}

function hourText(hour: number) {
  return new Date(2000, 0, 1, hour).toLocaleTimeString('en', { hour: 'numeric' })
}

export function WrappedPage() {
  const session = useSession()
  const player = usePlayer()
  const [period, setPeriod] = useState<Period>('week')
  const [offset, setOffset] = useState(0)
  const [loaded, setLoaded] = useState<{ since: number; events: ListeningEvent[] } | null>(null)
  const [failed, setFailed] = useState(false)
  const uid = session.user?.uid ?? null

  // Read from the start of the previous range (for the comparison), and further back for the
  // shorter ranges so "new artists" means new this season, not merely new since Monday.
  const now = Date.now()
  const range = rangeOf(period, now, offset)
  const since = Math.min(rangeOf(period, now, offset - 1).start, period === 'year' ? Infinity : range.start - NEW_ARTIST_LOOKBACK)

  useEffect(() => {
    if (!uid) return
    if (loaded && loaded.since <= since) return
    let live = true
    setFailed(false)
    loadListening(uid, since)
      .then((events) => live && setLoaded({ since, events }))
      .catch((error: unknown) => {
        console.error('wrapped', error)
        if (live) setFailed(true)
      })
    return () => {
      live = false
    }
  }, [uid, since, loaded])

  // What was played since the page loaded arrives through the live watch; merge it in by id.
  const events = useMemo(() => {
    const byId = new Map<string, ListeningEvent>()
    loaded?.events.forEach((e) => byId.set(e.id, e))
    session.events.forEach((e) => byId.set(e.id, e))
    return [...byId.values()]
  }, [loaded, session.events])

  if (!session.configured || !session.user) {
    return (
      <div className="page">
        <h1 className="page-title">Wrapped</h1>
        <div className="signin-panel">
          <p>Wrapped counts what you play on the web and on your phone, by day, week, month and year. Sign in with the account you use in the app to see yours.</p>
          {session.configured && (
            <button className="button primary" onClick={session.signIn} disabled={session.loading}>
              Sign in with Google
            </button>
          )}
        </div>
      </div>
    )
  }

  const noun = PERIODS.find((p) => p.id === period)!.noun
  const ready = loaded !== null && loaded.since <= since
  const result = ready ? wrap(events, period, now, offset) : null

  return (
    <div className="page wrapped">
      <header className="wrapped-hero">
        {result?.topSongs[0] && (
          <div className="collection-backdrop" aria-hidden="true">
            <img src={coverUrl(result.topSongs[0].track, 'small')} alt="" />
          </div>
        )}
        <div className="wrapped-controls">
          <div className="wrapped-tabs" role="tablist" aria-label="Period">
            {PERIODS.map((p) => (
              <button
                key={p.id}
                role="tab"
                aria-selected={period === p.id}
                onClick={() => {
                  setPeriod(p.id)
                  setOffset(0)
                }}
              >
                {p.tab}
              </button>
            ))}
          </div>
          <div className="wrapped-step">
            <button className="icon-button ghost" aria-label={`Previous ${noun}`} onClick={() => setOffset((o) => o - 1)}>
              <Icon name="back" />
            </button>
            <span className="wrapped-range">{rangeLabel(period, range.start, range.end, offset)}</span>
            <button className="icon-button ghost" aria-label={`Next ${noun}`} onClick={() => setOffset((o) => Math.min(0, o + 1))} disabled={offset === 0}>
              <Icon name="forward" />
            </button>
          </div>
        </div>
        {failed ? (
          <p className="empty">Couldn't load your listening. Check the connection and open Wrapped again.</p>
        ) : !result ? (
          <p className="wrapped-loading" aria-live="polite">Counting your plays…</p>
        ) : (
          <Headline result={result} noun={noun} current={offset === 0} onPlay={() => player.playTracks(result.topSongs.map((s) => s.track))} />
        )}
      </header>
      {result && result.plays > 0 && <Details result={result} noun={noun} onPlay={(index) => player.playTracks(result.topSongs.map((s) => s.track), index)} />}
    </div>
  )
}

function Headline({ result, noun, current, onPlay }: { result: Wrapped; noun: string; current: boolean; onPlay: () => void }) {
  if (result.plays === 0) {
    return (
      <div className="wrapped-headline">
        <h1 className="wrapped-title">{current ? `Nothing played this ${noun} yet` : `Nothing played this ${noun}`}</h1>
        <p className="wrapped-line">
          {current ? 'Play a few songs and your Wrapped fills in as you listen.' : 'Step back further, or pick another period.'}
        </p>
        {current && (
          <Link className="button primary large" to="/">
            Find something to play
          </Link>
        )}
      </div>
    )
  }
  const change =
    result.previousMinutes && result.previousMinutes >= 1
      ? Math.round(((result.minutes - result.previousMinutes) / result.previousMinutes) * 100)
      : null
  return (
    <div className="wrapped-headline">
      <p className="wrapped-number num">{minutesText(result.minutes)}</p>
      <h1 className="wrapped-title">{result.minutes >= 1 && result.minutes < 2 ? 'minute' : 'minutes'} of music this {noun}</h1>
      <p className="wrapped-line">
        {whole.format(result.plays)} {result.plays === 1 ? 'play' : 'plays'} of {whole.format(result.songs)} {result.songs === 1 ? 'song' : 'songs'} by{' '}
        {whole.format(result.artists)} {result.artists === 1 ? 'artist' : 'artists'}
        {change !== null && change !== 0 && `, ${Math.abs(change)}% ${change > 0 ? 'more' : 'less'} than the ${noun} before`}.
      </p>
      <button className="button primary large" onClick={onPlay}>
        <Icon name="play" size={18} /> Play your top songs
      </button>
    </div>
  )
}

function Details({ result, noun, onPlay }: { result: Wrapped; noun: string; onPlay: (index: number) => void }) {
  const [lead, ...rest] = result.topArtists
  const peak = result.peakHour ?? 0
  const tallest = Math.max(...result.byHour, 1)
  return (
    <>
      {lead && (
        <section className="wrapped-section wrapped-artists" aria-labelledby="wrapped-artist">
          <div className="wrapped-lead">
            <ArtistArt artist={lead} size="large" className="wrapped-lead-cover" />
            <div>
              <h2 id="wrapped-artist" className="wrapped-kicker">Your top artist</h2>
              <p className="wrapped-lead-name">{lead.name}</p>
              <p className="wrapped-meta num">
                {minutesText(lead.minutes)} min, {lead.plays} {lead.plays === 1 ? 'play' : 'plays'}
              </p>
            </div>
          </div>
          {rest.length > 0 && (
            <ol className="wrapped-list" start={2}>
              {rest.map((artist, index) => (
                <li key={artist.key}>
                  <span className="wrapped-rank num">{index + 2}</span>
                  <ArtistArt artist={artist} className="wrapped-row-art" />
                  <span className="wrapped-row-main">
                    <span className="wrapped-row-title">{artist.name}</span>
                    <span className="wrapped-row-sub num">{minutesText(artist.minutes)} min</span>
                  </span>
                </li>
              ))}
            </ol>
          )}
        </section>
      )}

      <section className="wrapped-section" aria-labelledby="wrapped-songs">
        <h2 id="wrapped-songs" className="wrapped-heading">Top songs</h2>
        <ol className="wrapped-list wrapped-songs">
          {result.topSongs.map((song, index) => (
            <li key={song.track.id}>
              <button className="wrapped-song" onClick={() => onPlay(index)} aria-label={`Play ${identify(song.track).cleanTitle}`}>
                <span className="wrapped-rank num">{index + 1}</span>
                <Cover track={song.track} className="wrapped-row-art" />
                <span className="wrapped-row-main">
                  <span className="wrapped-row-title">{identify(song.track).cleanTitle}</span>
                  <span className="wrapped-row-sub">{displayArtist(song.track)}</span>
                </span>
                <span className="wrapped-row-sub num">
                  {song.plays} {song.plays === 1 ? 'play' : 'plays'}
                </span>
              </button>
            </li>
          ))}
        </ol>
      </section>

      <section className="wrapped-section wrapped-when" aria-labelledby="wrapped-hours">
        <div>
          <h2 id="wrapped-hours" className="wrapped-heading">{listenerKind(peak)}</h2>
          <p className="wrapped-meta">You listened most around {hourText(peak)}.</p>
        </div>
        <div className="wrapped-hours" role="img" aria-label={`Listening by hour of day, highest around ${hourText(peak)}`}>
          {result.byHour.map((minutes, hour) => (
            <span key={hour} className={hour === peak ? 'is-peak' : undefined} style={{ height: `${Math.max(2, (minutes / tallest) * 100)}%` }} />
          ))}
        </div>
        <div className="wrapped-hour-axis num" aria-hidden="true">
          <span>12 AM</span>
          <span>6 AM</span>
          <span>12 PM</span>
          <span>6 PM</span>
        </div>
      </section>

      <section className="wrapped-section" aria-labelledby="wrapped-more">
        <h2 id="wrapped-more" className="wrapped-heading">Also this {noun}</h2>
        <dl className="wrapped-facts">
          {result.period !== 'day' && (
            <div>
              <dt>Longest streak</dt>
              <dd className="num">
                {result.streak} {result.streak === 1 ? 'day' : 'days'} in a row
              </dd>
            </div>
          )}
          {result.biggestDay && (
            <div>
              <dt>Biggest day</dt>
              <dd>
                {new Date(result.biggestDay.day).toLocaleDateString('en', { weekday: 'short', day: 'numeric', month: 'short' })},{' '}
                <span className="num">{minutesText(result.biggestDay.minutes)} min</span>
              </dd>
            </div>
          )}
          {result.newArtists && (
            <div>
              <dt>New artists</dt>
              <dd>
                {result.newArtists.length === 0
                  ? 'None, only artists you’d played before'
                  : result.newArtists.length <= 3
                    ? result.newArtists.join(', ')
                    : `${result.newArtists.slice(0, 3).join(', ')} and ${result.newArtists.length - 3} more`}
              </dd>
            </div>
          )}
        </dl>
      </section>
    </>
  )
}

/** The artist's photo once it is found; until then, and when there is none, their top song's cover. */
function ArtistArt({ artist, size = 'small', className }: { artist: TopArtist; size?: 'small' | 'large'; className: string }) {
  const [photo, setPhoto] = useState<{ name: string; url: string | null } | null>(null)
  useEffect(() => {
    let live = true
    artistPhoto(artist.name, artistChannel(artist.track, artist.name)).then((url) => live && setPhoto({ name: artist.name, url }))
    return () => {
      live = false
    }
  }, [artist.name, artist.track])
  const url = photo?.name === artist.name ? photo.url : null
  if (url) return <img className={`${className} artist-photo`} src={url} alt="" referrerPolicy="no-referrer" loading={size === 'large' ? 'eager' : 'lazy'} />
  return <Cover track={artist.track} size={size} className={className} lazy={size !== 'large'} />
}
