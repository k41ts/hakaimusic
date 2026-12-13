import { useMemo } from 'react'
import { Link } from 'react-router-dom'
import { CollectionCard, Shelf, SkeletonShelf, TrackCard } from '../components/Shelf.tsx'
import { api } from '../lib/api.ts'
import { identify } from '../lib/identity.ts'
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

export function Home() {
  const session = useSession()
  const profile = useMemo(() => buildProfile(session.events, session.notInterested), [session.events, session.notInterested])
  const recent = useMemo(() => recentlyPlayed(session.events), [session.events])
  const seeds = useMemo(() => pickSeeds(profile, 3), [profile])
  const exclude = useMemo(() => new Set(seeds.map((s) => s.id)), [seeds])
  const hasHistory = recent.length > 0

  return (
    <div className="page home">
      <header className="home-hero">
        <h1>{session.user ? `${greeting()}, ${session.user.displayName?.split(' ')[0] ?? 'you'}` : 'Play anything on YouTube, without the noise'}</h1>
        {!session.user && (
          <p>
            No ads between songs, no autoplaying video wall. {session.configured && 'Sign in to bring your playlists from the HakaiMusic app.'}
          </p>
        )}
        <div className="hero-actions">
          <Link className="button primary" to="/search">
            Search music
          </Link>
          {session.configured && !session.user && !session.loading && (
            <button className="button" onClick={session.signIn}>
              Sign in with Google
            </button>
          )}
        </div>
      </header>

      {session.user && session.playlists.length > 0 && (
        <div className="quick-grid">
          {session.playlists.slice(0, 6).map((playlist) => (
            <Link key={playlist.id} className="quick-tile" to={`/playlist/${playlist.id}`}>
              <span className="quick-art">
                {playlist.tracks.slice(0, 4).map((t) => (
                  <img key={t.id} src={t.thumbnailUrl ?? undefined} alt="" loading="lazy" />
                ))}
              </span>
              <span className="quick-title">{playlist.title}</span>
            </Link>
          ))}
        </div>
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
