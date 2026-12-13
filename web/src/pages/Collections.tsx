import { useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { Icon } from '../components/Icon.tsx'
import { CollectionCard, Shelf } from '../components/Shelf.tsx'
import { TrackList } from '../components/TrackRow.tsx'
import { api } from '../lib/api.ts'
import { art, formatTime } from '../lib/format.ts'
import type { RemoteCollection, Track } from '../lib/types.ts'
import { usePlayer } from '../state/player.tsx'
import { useSession } from '../state/session.tsx'

function totalLength(tracks: Track[]) {
  const ms = tracks.reduce((sum, t) => sum + (t.durationMs ?? 0), 0)
  return ms ? formatTime(ms / 1000) : null
}

function CollectionHeader(props: { kind: string; title: string; image?: string | null; detail?: string | null; tracks: Track[]; round?: boolean; children?: React.ReactNode }) {
  const player = usePlayer()
  return (
    <header className="collection-head">
      <div className={`collection-art${props.round ? ' is-round' : ''}`}>
        {props.image ? <img src={props.image} alt="" /> : <span className="card-blank" />}
      </div>
      <div className="collection-info">
        <span className="collection-kind">{props.kind}</span>
        <h1>{props.title}</h1>
        {props.detail && <p>{props.detail}</p>}
        <div className="collection-actions">
          <button className="play-button big" aria-label="Play" disabled={!props.tracks.length} onClick={() => player.playTracks(props.tracks)}>
            <Icon name="play" size={26} />
          </button>
          <button
            className="icon-button"
            aria-label="Shuffle play"
            disabled={!props.tracks.length}
            onClick={() => player.playTracks([...props.tracks].sort(() => Math.random() - 0.5))}
          >
            <Icon name="shuffle" />
          </button>
          {props.children}
        </div>
      </div>
    </header>
  )
}

/** A YouTube playlist or a channel's uploads, fetched through the proxy. */
export function RemoteCollectionPage({ type }: { type: 'playlist' | 'channel' }) {
  const { id = '' } = useParams()
  const session = useSession()
  const [data, setData] = useState<RemoteCollection | null>(null)
  const [error, setError] = useState(false)
  const [more, setMore] = useState(false)

  useEffect(() => {
    setData(null)
    setError(false)
    const load = type === 'playlist' ? api.playlist : api.channel
    load(id).then(setData, () => setError(true))
  }, [id, type])

  if (error) return <div className="page"><p className="empty">This {type} couldn't be loaded. It may be private or removed.</p></div>
  if (!data) return <div className="page"><div className="skeleton collection-skeleton" /></div>

  const loadMore = async () => {
    if (!data.continuation) return
    setMore(true)
    try {
      const page = await (type === 'playlist' ? api.playlist : api.channel)(id, data.continuation)
      const seen = new Set(data.tracks.map((t) => t.id))
      setData({ ...data, tracks: [...data.tracks, ...page.tracks.filter((t) => !seen.has(t.id))], continuation: page.continuation })
    } finally {
      setMore(false)
    }
  }

  const title = data.title ?? (type === 'playlist' ? 'Playlist' : 'Channel')
  return (
    <div className="page">
      <CollectionHeader
        kind={type === 'playlist' ? 'YouTube playlist' : 'Channel'}
        title={title}
        image={data.thumbnailUrl ?? art(data.tracks[0]?.thumbnailUrl)}
        detail={`${data.tracks.length}${data.continuation ? '+' : ''} songs`}
        tracks={data.tracks}
        round={type === 'channel'}
      >
        {session.user && type === 'playlist' && data.tracks.length > 0 && (
          <button className="button" onClick={() => session.createPlaylist(title, data.tracks)}>
            Save to my library
          </button>
        )}
      </CollectionHeader>
      <TrackList tracks={data.tracks} showIndex={type === 'playlist'} />
      {data.continuation && (
        <button className="button load-more" onClick={loadMore} disabled={more}>
          {more ? 'Loading…' : 'Load more'}
        </button>
      )}
    </div>
  )
}

export function UserPlaylistPage() {
  const { id = '' } = useParams()
  const session = useSession()
  const navigate = useNavigate()
  const playlist = session.playlists.find((p) => p.id === id)

  if (!session.user) return <div className="page"><p className="empty">Sign in to open your playlists.</p></div>
  if (!playlist) return <div className="page"><p className="empty">This playlist isn't in your library. It may have been deleted on another device.</p></div>

  const detail = [`${playlist.tracks.length} songs`, totalLength(playlist.tracks)].filter(Boolean).join(', ')
  return (
    <div className="page">
      <CollectionHeader kind="Playlist" title={playlist.title} image={playlist.tracks[0]?.thumbnailUrl} detail={detail} tracks={playlist.tracks}>
        <button
          className="button"
          onClick={() => {
            const title = window.prompt('Rename playlist', playlist.title)
            if (title) session.renamePlaylist(playlist.id, title)
          }}
        >
          Rename
        </button>
        <button
          className="icon-button"
          aria-label="Delete playlist"
          onClick={async () => {
            if (!window.confirm(`Delete “${playlist.title}”? It will also disappear from your phone.`)) return
            await session.deletePlaylist(playlist.id)
            navigate('/library')
          }}
        >
          <Icon name="trash" />
        </button>
      </CollectionHeader>
      {playlist.tracks.length === 0 ? (
        <p className="empty">
          Empty for now. <Link to="/search">Search</Link> for a song and add it with ⋯.
        </p>
      ) : (
        <TrackList tracks={playlist.tracks} playlistId={playlist.id} showIndex />
      )}
    </div>
  )
}

export function Library() {
  const session = useSession()
  if (!session.configured) {
    return (
      <div className="page">
        <h1 className="page-title">Library</h1>
        <p className="empty">Accounts aren't set up on this build, so there's no library to show. Search and playback still work.</p>
      </div>
    )
  }
  if (!session.user) {
    return (
      <div className="page">
        <h1 className="page-title">Library</h1>
        <div className="signin-panel">
          <p>Sign in with the Google account you use in the HakaiMusic app and your playlists and history show up here.</p>
          <button className="button primary" onClick={session.signIn} disabled={session.loading}>
            Sign in with Google
          </button>
        </div>
      </div>
    )
  }
  return (
    <div className="page">
      <div className="library-head">
        <h1 className="page-title">Library</h1>
        <button
          className="button primary"
          onClick={async () => {
            const title = window.prompt('Playlist name', 'New playlist')
            if (title) await session.createPlaylist(title)
          }}
        >
          New playlist
        </button>
      </div>
      {session.playlists.length === 0 ? (
        <p className="empty">No playlists yet. Make one here, or add songs from search with ⋯.</p>
      ) : (
        <Shelf title="Playlists">
          {session.playlists.map((p) => (
            <CollectionCard key={p.id} to={`/playlist/${p.id}`} title={p.title} subtitle={`${p.tracks.length} songs`} image={p.tracks[0]?.thumbnailUrl} />
          ))}
        </Shelf>
      )}
      <section className="account">
        {session.user.photoURL ? <img src={session.user.photoURL} alt="" referrerPolicy="no-referrer" /> : <Icon name="user" size={32} />}
        <div>
          <strong>{session.user.displayName ?? 'Signed in'}</strong>
          <span>{session.user.email}</span>
        </div>
        <button className="button" onClick={session.signOut}>
          Sign out
        </button>
      </section>
    </div>
  )
}
