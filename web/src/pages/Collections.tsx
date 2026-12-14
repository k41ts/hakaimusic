import { useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { coverUrl } from '../components/Cover.tsx'
import { Icon } from '../components/Icon.tsx'
import { Mosaic, newPlaylist } from '../components/Chrome.tsx'
import { TrackList } from '../components/TrackRow.tsx'
import { api } from '../lib/api.ts'
import { artistPhoto } from '../lib/artistPhoto.ts'
import { art } from '../lib/format.ts'
import type { RemoteCollection, Track } from '../lib/types.ts'
import { usePlayer } from '../state/player.tsx'
import { askConfirm, askText } from '../state/dialog.tsx'
import { useSession } from '../state/session.tsx'

function totalLength(tracks: Track[]) {
  const ms = tracks.reduce((sum, t) => sum + (t.durationMs ?? 0), 0)
  if (!ms) return null
  const minutes = Math.round(ms / 60000)
  return minutes >= 60 ? `${Math.floor(minutes / 60)} h ${minutes % 60} min` : `${minutes} min`
}

function CollectionHeader(props: {
  kind: string
  title: string
  image?: string | null
  mosaic?: Track[]
  detail?: string | null
  tracks: Track[]
  round?: boolean
  children?: React.ReactNode
}) {
  const player = usePlayer()
  const playingHere = !!player.current && props.tracks.some((t) => t.id === player.current?.id)
  // A blurred cover behind the header: the playlist's first song, or the channel's own picture.
  const first = props.mosaic?.[0] ?? props.tracks[0]
  const backdrop = first ? coverUrl(first, 'small') : props.image
  return (
    <header className="collection-head">
      {backdrop && (
        <div className="collection-backdrop" aria-hidden>
          <img src={backdrop} alt="" referrerPolicy="no-referrer" />
        </div>
      )}
      {props.mosaic ? (
        <Mosaic tracks={props.mosaic} size={168} />
      ) : (
        <div className={`collection-art${props.round ? ' is-round' : ''}`}>{props.image ? <img src={props.image} alt="" referrerPolicy="no-referrer" /> : <span className="card-blank" />}</div>
      )}
      <div className="collection-info">
        <h1>{props.title}</h1>
        <p className="collection-detail num">{[props.kind, props.detail].filter(Boolean).join(', ')}</p>
        <div className="collection-actions">
          <button
            className="button primary"
            disabled={!props.tracks.length}
            onClick={() => (playingHere ? player.toggle() : player.playTracks(props.tracks))}
          >
            <Icon name={playingHere && player.playing ? 'pause' : 'play'} size={16} />
            {playingHere && player.playing ? 'Pause' : 'Play'}
          </button>
          <button
            className="button"
            disabled={!props.tracks.length}
            onClick={() => player.playTracks([...props.tracks].sort(() => Math.random() - 0.5))}
          >
            <Icon name="shuffle" size={16} />
            Shuffle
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
  const [photo, setPhoto] = useState<{ id: string; url: string | null } | null>(null)

  // An artist's channel shows the photo from their YouTube Music page, not the small avatar.
  useEffect(() => {
    if (type !== 'channel' || !data?.title) return
    let live = true
    artistPhoto(data.title, id).then((url) => live && setPhoto({ id, url }))
    return () => {
      live = false
    }
  }, [type, id, data?.title])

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
        kind={type === 'channel' ? 'Channel' : id.startsWith('OLAK5uy_') ? 'Album' : 'YouTube playlist'}
        title={title}
        image={(photo?.id === id ? photo.url : null) ?? data.thumbnailUrl ?? art(data.tracks[0]?.thumbnailUrl)}
        detail={`${data.tracks.length}${data.continuation ? '+' : ''} ${data.tracks.length === 1 && !data.continuation ? 'song' : 'songs'}`}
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
      <CollectionHeader kind="Your playlist" title={playlist.title} mosaic={playlist.tracks} detail={detail} tracks={playlist.tracks}>
        <button
          className="icon-button outlined"
          aria-label="Rename playlist"
          title="Rename"
          onClick={async () => {
            const title = await askText('Rename playlist', { value: playlist.title, action: 'Rename' })
            if (title) session.renamePlaylist(playlist.id, title)
          }}
        >
          <Icon name="pencil" size={16} />
        </button>
        <button
          className="icon-button outlined"
          aria-label="Delete playlist"
          title="Delete"
          onClick={async () => {
            const sure = await askConfirm(`Delete “${playlist.title}”?`, {
              body: 'It disappears from your phone too. The songs stay on YouTube.',
              action: 'Delete playlist',
            })
            if (!sure) return
            await session.deletePlaylist(playlist.id)
            navigate('/library')
          }}
        >
          <Icon name="trash" size={16} />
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

/** Lets someone start their recommendations over, e.g. after a shared device or a phase they're done with. */
function TasteReset() {
  const session = useSession()
  const [busy, setBusy] = useState(false)
  const plays = session.events.length
  const rejected = session.notInterested.length
  const empty = plays === 0 && rejected === 0
  // The history watch stops at 500 events, so past that the real count is unknown.
  const playsText = plays >= 500 ? '500+ plays' : `${plays} ${plays === 1 ? 'play' : 'plays'}`

  const reset = async () => {
    const sure = await askConfirm('Reset your recommendations?', {
      body: 'Home and Up next forget what you’ve played and every song you marked “Not interested”, here and on your phone after its next sync. Your playlists and your Wrapped stay.',
      action: 'Reset',
    })
    if (!sure) return
    setBusy(true)
    await session.resetTaste()
    setBusy(false)
  }

  return (
    <section className="taste-reset" aria-labelledby="taste-reset-title">
      <div>
        <h2 id="taste-reset-title">Recommendations</h2>
        <p>{empty ? 'Nothing learned yet. Play a few songs and Home starts picking for you.' : `Learned from ${playsText} and ${rejected} ${rejected === 1 ? 'song' : 'songs'} marked “Not interested”.`}</p>
      </div>
      <button className="button" onClick={reset} disabled={busy || empty}>
        {busy ? 'Resetting…' : 'Reset recommendations'}
      </button>
    </section>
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
          onClick={() => newPlaylist(session.createPlaylist)}
        >
          New playlist
        </button>
      </div>
      {session.playlists.length === 0 ? (
        <p className="empty">No playlists yet. Make one here, or add songs from search with ⋯.</p>
      ) : (
        <section className="library-grid" aria-label="Playlists">
          {session.playlists.map((p) => (
            <Link key={p.id} className="card card-hit library-card" to={`/playlist/${p.id}`}>
              <Mosaic tracks={p.tracks} size={160} />
              <span className="card-title">{p.title}</span>
              <span className="card-sub">{p.tracks.length} {p.tracks.length === 1 ? 'song' : 'songs'}</span>
            </Link>
          ))}
        </section>
      )}
      <TasteReset />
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
