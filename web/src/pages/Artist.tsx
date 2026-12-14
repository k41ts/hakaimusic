import { useEffect, useState } from 'react'
import { useParams } from 'react-router-dom'
import { Icon } from '../components/Icon.tsx'
import { CollectionCard, Shelf, TrackCard } from '../components/Shelf.tsx'
import { TrackRow } from '../components/TrackRow.tsx'
import { api } from '../lib/api.ts'
import type { ArtistPage, ArtistRelease, Track } from '../lib/types.ts'
import { usePlayer } from '../state/player.tsx'
import { RemoteCollectionPage } from './Collections.tsx'

const POPULAR_SHOWN = 5
const POPULAR_MORE = 10

/**
 * `/channel/:id`: an artist gets an artist page, anything else the channel's uploads. Every link to
 * a song's artist points here, so they all land on the artist page without knowing which it is.
 */
export function ChannelPage() {
  const { id = '' } = useParams()
  const [state, setState] = useState<{ id: string; artist: ArtistPage | null } | null>(null)

  useEffect(() => {
    let live = true
    api.artistPage(id).then(
      (page) => live && setState({ id, artist: page.artist }),
      // The artist lookup failing is no reason to show nothing: the channel page still works.
      () => live && setState({ id, artist: null }),
    )
    return () => {
      live = false
    }
  }, [id])

  if (state?.id !== id) return <div className="page"><div className="skeleton artist-skeleton" /></div>
  return state.artist ? <Artist artist={state.artist} /> : <RemoteCollectionPage type="channel" />
}

function Artist({ artist }: { artist: ArtistPage }) {
  const player = usePlayer()
  const [showMore, setShowMore] = useState(false)
  const [discography, setDiscography] = useState<'albums' | 'singles'>(artist.albums.length ? 'albums' : 'singles')
  const [aboutOpen, setAboutOpen] = useState(false)

  // Past the five with play counts, "See more" goes on down the artist's songs.
  const popularIds = new Set(artist.popular.map((t) => t.id))
  const popular: (Track & { plays?: string | null })[] = showMore
    ? [...artist.popular, ...artist.songs.filter((t) => !popularIds.has(t.id))].slice(0, POPULAR_MORE)
    : artist.popular.slice(0, POPULAR_SHOWN)
  const canShowMore = artist.popular.length + artist.songs.filter((t) => !popularIds.has(t.id)).length > POPULAR_SHOWN

  const songs = artist.songs.length ? artist.songs : artist.popular
  // A song played from Popular goes on with the rest of the artist's songs, not with whatever the
  // radio would pick after five of them.
  const shownIds = new Set(popular.map((t) => t.id))
  const popularQueue = [...popular, ...songs.filter((t) => !shownIds.has(t.id))]
  const playingHere = !!player.current && songs.some((t) => t.id === player.current?.id)
  const releases = discography === 'albums' ? artist.albums : artist.singles

  return (
    <div className="page artist-page">
      <header className={`artist-hero${artist.bannerUrl ? ' has-banner' : ''}`}>
        {(artist.bannerUrl ?? artist.photoUrl) && (
          <div className="artist-hero-art" aria-hidden>
            <img src={artist.bannerUrl ?? artist.photoUrl ?? undefined} alt="" referrerPolicy="no-referrer" />
          </div>
        )}
        <div className="artist-hero-text">
          <span className="artist-kind">Artist</span>
          <h1>{artist.name}</h1>
          {artist.monthlyListeners && <p className="artist-listeners num">{artist.monthlyListeners} monthly listeners</p>}
        </div>
      </header>

      <div className="artist-actions">
        <button
          className="play-round"
          disabled={!songs.length}
          aria-label={playingHere && player.playing ? `Pause ${artist.name}` : `Play ${artist.name}`}
          onClick={() => (playingHere ? player.toggle() : player.playTracks(songs))}
        >
          <Icon name={playingHere && player.playing ? 'pause' : 'play'} size={24} />
        </button>
        <button
          className="icon-button large"
          disabled={!songs.length}
          aria-label={`Shuffle ${artist.name}`}
          title="Shuffle"
          onClick={() => player.playTracks([...songs].sort(() => Math.random() - 0.5))}
        >
          <Icon name="shuffle" size={22} />
        </button>
      </div>

      {popular.length > 0 && (
        <section className="section artist-popular" aria-labelledby="popular-title">
          <h2 id="popular-title">Popular</h2>
          <div className="track-list">
            {popular.map((track, i) => (
              <TrackRow key={track.id} track={track} list={popularQueue} position={i} showIndex detail={track.plays ?? null} />
            ))}
          </div>
          {canShowMore && (
            <button className="text-button" onClick={() => setShowMore(!showMore)}>
              {showMore ? 'Show less' : 'See more'}
            </button>
          )}
        </section>
      )}

      {(artist.albums.length > 0 || artist.singles.length > 0) && (
        <section className="section" aria-labelledby="discography-title">
          <h2 id="discography-title">Discography</h2>
          <div className="chips" role="tablist" aria-label="Discography">
            {artist.albums.length > 0 && (
              <button className="chip" role="tab" aria-selected={discography === 'albums'} onClick={() => setDiscography('albums')}>
                Albums
              </button>
            )}
            {artist.singles.length > 0 && (
              <button className="chip" role="tab" aria-selected={discography === 'singles'} onClick={() => setDiscography('singles')}>
                Singles and EPs
              </button>
            )}
          </div>
          <div className="shelf-row">
            {releases.map((release) => (
              <ReleaseCard key={release.playlistId} release={release} />
            ))}
          </div>
        </section>
      )}

      {artist.videos.length > 0 && (
        <Shelf title="Music videos">
          {artist.videos.map((video) => (
            <TrackCard key={video.id} track={video} />
          ))}
        </Shelf>
      )}

      {artist.featuredOn.length > 0 && (
        <Shelf title={`Featuring ${artist.name}`}>
          {artist.featuredOn.map((p) => (
            <CollectionCard key={p.id} to={`/yt-playlist/${p.id}`} title={p.title} subtitle={p.author} image={p.thumbnailUrl} />
          ))}
        </Shelf>
      )}

      {artist.related.length > 0 && (
        <Shelf title="Fans also like">
          {artist.related.map((a) => (
            <CollectionCard key={a.id} to={`/channel/${a.id}`} title={a.name} subtitle="Artist" image={a.photoUrl} round />
          ))}
        </Shelf>
      )}

      {artist.playlists.length > 0 && (
        <Shelf title="Artist playlists">
          {artist.playlists.map((p) => (
            <CollectionCard key={p.id} to={`/yt-playlist/${p.id}`} title={p.title} subtitle={p.author} image={p.thumbnailUrl} />
          ))}
        </Shelf>
      )}

      {(artist.about || artist.monthlyListeners) && (
        <section className="section" aria-labelledby="about-title">
          <h2 id="about-title">About</h2>
          <div className="artist-about">
            {artist.photoUrl && <img className="artist-about-photo" src={artist.photoUrl} alt="" loading="lazy" referrerPolicy="no-referrer" />}
            <div className="artist-about-text">
              <dl className="artist-stats num">
                {artist.monthlyListeners && (
                  <div>
                    <dt>Monthly listeners</dt>
                    <dd>{artist.monthlyListeners}</dd>
                  </div>
                )}
                {artist.subscribers && (
                  <div>
                    <dt>Subscribers</dt>
                    <dd>{artist.subscribers}</dd>
                  </div>
                )}
                {artist.views && (
                  <div>
                    <dt>Views</dt>
                    <dd>{artist.views.replace(/\s*views$/i, '')}</dd>
                  </div>
                )}
              </dl>
              {artist.about && (
                <>
                  <p className={`artist-bio${aboutOpen ? ' is-open' : ''}`}>{artist.about}</p>
                  <button className="text-button" onClick={() => setAboutOpen(!aboutOpen)}>
                    {aboutOpen ? 'Show less' : 'Read more'}
                  </button>
                </>
              )}
            </div>
          </div>
        </section>
      )}
    </div>
  )
}

function ReleaseCard({ release }: { release: ArtistRelease }) {
  return (
    <CollectionCard
      to={`/yt-playlist/${release.playlistId}`}
      title={release.title}
      subtitle={[release.year, release.kind].filter(Boolean).join(' • ')}
      image={release.thumbnailUrl}
    />
  )
}
