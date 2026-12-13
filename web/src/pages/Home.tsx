import { useMemo } from 'react'
import { Link } from 'react-router-dom'
import { Mosaic } from '../components/Chrome.tsx'
import { Icon } from '../components/Icon.tsx'
import { CollectionCard, Shelf, SkeletonShelf, TrackCard } from '../components/Shelf.tsx'
import { usePlayer } from '../state/player.tsx'
import { api } from '../lib/api.ts'
import { displayArtist, identify } from '../lib/identity.ts'
import { cover } from '../components/Shelf.tsx'
import { Cover } from '../components/Cover.tsx'
import { buildProfile, pickSeeds, rank, recentlyPlayed } from '../lib/recommend.ts'
import type { Track } from '../lib/types.ts'
import { useAsync } from '../lib/useAsync.ts'
import { useSession } from '../state/session.tsx'

const STARTERS = [
  { title: 'New this week', query: 'new music this week official audio' },
  { title: 'Indonesian hits', query: 'lagu indonesia terpopuler official' },
  { title: 'J-pop and anime', query: 'jpop anime opening official' },
]

function greeting() {
  const hour = new Date().getHours()
  return hour < 5 ? 'Up late' : hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening'
}

function TrackShelf({ title, subtitle, tracks, recommended }: { title: string; subtitle?: string; tracks: Track[]; recommended?: boolean }) {
  if (tracks.length === 0) return null
  return (
    <Shelf title={title} subtitle={subtitle}>
      {tracks.map((track, i) => (
        <TrackCard key={track.id} track={track} list={tracks} position={i} recommended={recommended} />
      ))}
    </Shelf>
  )
}

function StarterShelf({ title, query }: { title: string; query: string }) {
  const { data, loading } = useAsync(`starter:${query}`, (signal) => api.search(query, 'songs', null, signal))
  if (loading) return <SkeletonShelf />
  const tracks = rank(
    (data?.results ?? []).flatMap((r) => (r.kind === 'track' ? [r.track] : [])),
    buildProfile([], []),
    { perArtist: 2, limit: 14, novelOnly: false },
  )
  return <TrackShelf title={title} tracks={tracks} />
}

function BecauseShelf({ seed, exclude }: { seed: Track; exclude: Set<string> }) {
  const session = useSession()
  const { data, loading } = useAsync(`related:${seed.id}`, (signal) => api.related(seed.id, signal))
  const profile = useMemo(() => buildProfile(session.events, session.notInterested), [session.events, session.notInterested])
  if (loading) return <SkeletonShelf />
  const tracks = rank(data?.tracks ?? [], profile, { exclude, perArtist: 2, limit: 14 })
  return <TrackShelf title={`Because you played ${identify(seed).cleanTitle}`} tracks={tracks} recommended />
}

/** The big picture at the top of Home: one song, its frame filling the width, ready to play. */
function Billboard({ track, line }: { track: Track; line: string }) {
  const player = usePlayer()
  const identity = identify(track)
  const active = player.current?.id === track.id
  return (
    <section className="billboard" aria-label="Featured song">
      <img className="billboard-img" src={cover(track)} alt="" />
      <Cover track={track} size="large" className="billboard-cover" lazy={false} />
      <div className="billboard-body">
        <p className="billboard-line">{line}</p>
        <h1 className="billboard-title">{identity.cleanTitle}</h1>
        <p className="billboard-artist">{displayArtist(track)}</p>
        <div className="billboard-actions">
          <button className="button primary large" onClick={() => (active ? player.toggle() : player.playRadio(track))}>
            <Icon name={active && player.playing ? 'pause' : 'play'} size={20} />
            {active && player.playing ? 'Pause' : 'Play'}
          </button>
          {track.channelId && (
            <Link className="button soft large" to={`/channel/${track.channelId}`}>
              More by {displayArtist(track)}
            </Link>
          )}
        </div>
      </div>
    </section>
  )
}

export function Home() {
  const session = useSession()
  const player = usePlayer()
  const profile = useMemo(() => buildProfile(session.events, session.notInterested), [session.events, session.notInterested])
  const recent = useMemo(() => recentlyPlayed(session.events), [session.events])
  const seeds = useMemo(() => pickSeeds(profile, 3), [profile])
  const exclude = useMemo(() => new Set(seeds.map((s) => s.id)), [seeds])
  const hasHistory = recent.length > 0

  const weekAgo = Date.now() - 7 * 24 * 3600 * 1000
  const playedThisWeek = session.events.filter((e) => e.startedAt >= weekAgo).length

  // The billboard shows the last song played, or the top new release for someone new.
  const starter = STARTERS[0]
  const fresh = useAsync(hasHistory ? null : `starter:${starter.query}`, (signal) => api.search(starter.query, 'songs', null, signal))
  const featured = recent[0] ?? fresh.data?.results.find((r) => r.kind === 'track')?.track ?? null
  const name = session.user?.displayName?.split(' ')[0]
  const line = hasHistory
    ? `${greeting()}${name ? `, ${name}` : ''}. ${playedThisWeek > 0 ? `${playedThisWeek} ${playedThisWeek === 1 ? 'song' : 'songs'} this week. ` : ''}Pick up where you left off.`
    : session.user
      ? `${greeting()}, ${name ?? 'you'}. New this week:`
      : 'New this week, with no ads in between.'

  return (
    <div className="page home">
      {featured ? <Billboard track={featured} line={line} /> : <div className="billboard is-loading" aria-hidden />}

      {session.user && session.playlists.length > 0 && (
        <section className="quick" aria-label="Your playlists">
          {session.playlists.slice(0, 6).map((playlist) => (
            <div key={playlist.id} className="quick-tile">
              <Link className="quick-link" to={`/playlist/${playlist.id}`}>
                <Mosaic tracks={playlist.tracks} size={56} />
                <span className="quick-text">
                  <span className="quick-title">{playlist.title}</span>
                  <span className="quick-count">{playlist.tracks.length} {playlist.tracks.length === 1 ? 'song' : 'songs'}</span>
                </span>
              </Link>
              {playlist.tracks.length > 0 && (
                <button className="play-button small quick-play" aria-label={`Play ${playlist.title}`} onClick={() => player.playTracks(playlist.tracks)}>
                  <Icon name="play" size={16} />
                </button>
              )}
            </div>
          ))}
        </section>
      )}

      {hasHistory && <TrackShelf title="Jump back in" tracks={recent} />}
      {seeds.map((seed) => (
        <BecauseShelf key={seed.id} seed={seed} exclude={exclude} />
      ))}
      {STARTERS.slice(0, hasHistory ? 1 : 3).map((starter) => (
        <StarterShelf key={starter.query} {...starter} />
      ))}
      {!hasHistory && session.user && (
        <Shelf title="Your mixes start here">
          <CollectionCard to="/search" title="Play a few songs" subtitle="Home learns from what you finish" />
        </Shelf>
      )}
    </div>
  )
}
