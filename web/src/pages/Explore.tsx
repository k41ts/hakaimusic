import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { CollectionCard, Shelf, SkeletonShelf } from '../components/Shelf.tsx'
import { TrackList } from '../components/TrackRow.tsx'
import { api } from '../lib/api.ts'
import type { ExplorePage, MoodPage } from '../lib/types.ts'

const TRENDING_SHOWN = 10
/** A few moods to start with, so what is trending is not pushed a screen down. */
const MOODS_SHOWN = 8

/** What Search shows before anything is typed, like Spotify's "Browse all". */
export function BrowseAll() {
  const [page, setPage] = useState<ExplorePage | null>(null)
  const [failed, setFailed] = useState(false)
  const [allMoods, setAllMoods] = useState(false)

  useEffect(() => {
    api.explore().then(setPage, () => setFailed(true))
  }, [])

  if (failed) return <p className="empty">Find a song, an artist or a playlist. Results come straight from YouTube.</p>
  if (!page) return <div className="browse-all"><SkeletonShelf /><SkeletonShelf /></div>

  return (
    <div className="browse-all">
      {page.moods.length > 0 && (
        <section className="section" aria-labelledby="browse-title">
          <h2 id="browse-title">Browse all</h2>
          <div className="mood-grid">
            {(allMoods ? page.moods : page.moods.slice(0, MOODS_SHOWN)).map((mood) => (
              <Link
                key={mood.params}
                className="mood-tile"
                to={`/mood/${encodeURIComponent(mood.params)}`}
                style={mood.color ? { ['--mood' as string]: mood.color } : undefined}
              >
                {mood.title}
              </Link>
            ))}
          </div>
          {page.moods.length > MOODS_SHOWN && (
            <button className="text-button" onClick={() => setAllMoods(!allMoods)}>
              {allMoods ? 'Show less' : `See all ${page.moods.length}`}
            </button>
          )}
        </section>
      )}

      {page.trending.length > 0 && (
        <section className="section">
          <h2>Trending now</h2>
          <TrackList tracks={page.trending.slice(0, TRENDING_SHOWN)} showIndex radio />
        </section>
      )}

      {page.newReleases.length > 0 && (
        <Shelf title="New releases">
          {page.newReleases.map((release) => (
            <CollectionCard
              key={release.playlistId}
              to={`/yt-playlist/${release.playlistId}`}
              title={release.title}
              subtitle={release.kind}
              image={release.thumbnailUrl}
            />
          ))}
        </Shelf>
      )}

      {page.charts.length > 0 && (
        <Shelf title="Charts">
          {page.charts.map((chart) => (
            <CollectionCard key={chart.id} to={`/yt-playlist/${chart.id}`} title={chart.title} subtitle={chart.author} image={chart.thumbnailUrl} />
          ))}
        </Shelf>
      )}

      {page.topArtists.length > 0 && (
        <Shelf title="Top artists">
          {page.topArtists.map((artist) => (
            <CollectionCard key={artist.id} to={`/channel/${artist.id}`} title={artist.name} subtitle="Artist" image={artist.photoUrl} round />
          ))}
        </Shelf>
      )}
    </div>
  )
}

/** One mood or genre: YouTube Music's playlists for it, shelf by shelf. */
export function MoodView() {
  const { params = '' } = useParams()
  const [page, setPage] = useState<{ params: string; data: MoodPage } | null>(null)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    let live = true
    setFailed(false)
    api.mood(params).then(
      (data) => live && setPage({ params, data }),
      () => live && setFailed(true),
    )
    return () => {
      live = false
    }
  }, [params])

  if (failed) return <div className="page"><p className="empty">This page couldn't be loaded. Check your connection and try again.</p></div>
  const data = page?.params === params ? page.data : null
  return (
    <div className="page">
      <h1 className="page-title">{data?.title ?? ' '}</h1>
      {!data ? (
        <>
          <SkeletonShelf />
          <SkeletonShelf />
        </>
      ) : (
        data.sections.map((section) => (
          <Shelf key={section.title} title={section.title}>
            {section.playlists.map((playlist) => (
              <CollectionCard key={playlist.id} to={`/yt-playlist/${playlist.id}`} title={playlist.title} subtitle={playlist.author} image={playlist.thumbnailUrl} />
            ))}
          </Shelf>
        ))
      )}
    </div>
  )
}
