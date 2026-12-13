import { useRef, type ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { displayArtist, identify } from '../lib/identity.ts'
import type { Track } from '../lib/types.ts'
import { usePlayer } from '../state/player.tsx'
import { Cover, coverUrl } from './Cover.tsx'
import { Icon } from './Icon.tsx'
import { TrackMenu } from './TrackMenu.tsx'

/** A track's square artwork URL at row and card size. */
export const cover = (track: Pick<Track, 'id' | 'thumbnailUrl'>) => coverUrl(track, 'small')

export function Shelf({ title, subtitle, children }: { title: string; subtitle?: ReactNode; children: ReactNode }) {
  const row = useRef<HTMLDivElement>(null)
  const page = (dir: 1 | -1) => row.current?.scrollBy({ left: dir * row.current.clientWidth * 0.9, behavior: 'smooth' })
  return (
    <section className="shelf">
      <header className="shelf-head">
        <div className="shelf-titles">
          <h2>{title}</h2>
          {subtitle && <p>{subtitle}</p>}
        </div>
        <div className="shelf-arrows">
          <button className="icon-button" aria-label={`Scroll ${title} back`} onClick={() => page(-1)}>
            <Icon name="back" size={16} />
          </button>
          <button className="icon-button" aria-label={`Scroll ${title} forward`} onClick={() => page(1)}>
            <Icon name="forward" size={16} />
          </button>
        </div>
      </header>
      <div className="shelf-row" ref={row}>
        {children}
      </div>
    </section>
  )
}

/** A song on a Home shelf. Shelves are loose picks, not albums: it plays alone and its radio follows. */
export function TrackCard({ track, recommended }: { track: Track; recommended?: boolean }) {
  const player = usePlayer()
  const active = player.current?.id === track.id
  const playing = active && player.playing
  const identity = identify(track)
  return (
    <article className={`card${active ? ' is-active' : ''}`}>
      <button
        className="card-hit"
        aria-label={playing ? `Pause ${identity.cleanTitle}` : `Play ${identity.cleanTitle}`}
        onClick={() => (active ? player.toggle() : player.playRadio(track))}
      >
        <span className="card-art">
          <Cover track={track} />
          <span className="card-play" aria-hidden>
            <Icon name={playing ? 'pause' : 'play'} size={18} />
          </span>
        </span>
        <span className="card-title">
          {playing && <span className="eq" aria-hidden />}
          {identity.cleanTitle}
        </span>
        <span className="card-sub">{displayArtist(track)}</span>
      </button>
      <div className="card-menu">
        <TrackMenu track={track} recommended={recommended} />
      </div>
    </article>
  )
}

export function CollectionCard({ to, title, subtitle, image, round }: { to: string; title: string; subtitle?: string | null; image?: string | null; round?: boolean }) {
  return (
    <Link className={`card card-hit${round ? ' is-person' : ''}`} to={to}>
      <span className={`card-art${round ? ' is-round' : ''}`}>{image ? <img src={image} alt="" loading="lazy" referrerPolicy="no-referrer" /> : <span className="card-blank" />}</span>
      <span className="card-title">{title}</span>
      {subtitle && <span className="card-sub">{subtitle}</span>}
    </Link>
  )
}

export function SkeletonShelf() {
  return (
    <div className="shelf" aria-hidden>
      <div className="skeleton skeleton-title" />
      <div className="shelf-row">
        {Array.from({ length: 6 }, (_, i) => (
          <div className="card" key={i}>
            <div className="skeleton card-art" />
            <div className="skeleton skeleton-line" />
            <div className="skeleton skeleton-line short" />
          </div>
        ))}
      </div>
    </div>
  )
}
