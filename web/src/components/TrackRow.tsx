import { art, formatMs } from '../lib/format.ts'
import { displayArtist, identify } from '../lib/identity.ts'
import type { Track } from '../lib/types.ts'
import { usePlayer } from '../state/player.tsx'
import { TrackMenu } from './TrackMenu.tsx'

interface Props {
  track: Track
  /** The list this row belongs to — playing a row queues the whole list from here. */
  list: Track[]
  position: number
  playlistId?: string
  recommended?: boolean
  showIndex?: boolean
}

export function TrackRow({ track, list, position, playlistId, recommended, showIndex }: Props) {
  const player = usePlayer()
  const active = player.current?.id === track.id
  const identity = identify(track)

  return (
    <div className={`track-row${active ? ' is-active' : ''}`}>
      <button
        className="track-main"
        onClick={() => (active ? player.toggle() : player.playTracks(list, position))}
        aria-label={active && player.playing ? `Pause ${identity.cleanTitle}` : `Play ${identity.cleanTitle}`}
      >
        {showIndex && <span className="track-index">{active && player.playing ? <span className="eq" aria-hidden /> : position + 1}</span>}
        <img className="track-art" src={art(track.thumbnailUrl, track.id, "small")} alt="" loading="lazy" />
        <span className="track-text">
          <span className="track-title">{identity.cleanTitle}</span>
          <span className="track-sub">{displayArtist(track)}</span>
        </span>
        <span className="track-duration">{formatMs(track.durationMs)}</span>
      </button>
      <TrackMenu track={track} playlistId={playlistId} recommended={recommended} />
    </div>
  )
}

export function TrackList(props: { tracks: Track[]; playlistId?: string; recommended?: boolean; showIndex?: boolean }) {
  return (
    <div className="track-list">
      {props.tracks.map((track, i) => (
        <TrackRow
          key={`${track.id}-${i}`}
          track={track}
          list={props.tracks}
          position={i}
          playlistId={props.playlistId}
          recommended={props.recommended}
          showIndex={props.showIndex}
        />
      ))}
    </div>
  )
}
