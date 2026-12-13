import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from 'react'
import { createPortal } from 'react-dom'
import { useNavigate } from 'react-router-dom'
import { identify } from '../lib/identity.ts'
import type { Track } from '../lib/types.ts'
import { usePlayer } from '../state/player.tsx'
import { useSession } from '../state/session.tsx'
import { askText } from '../state/dialog.tsx'
import { Icon } from './Icon.tsx'

interface Props {
  track: Track
  /** Set when the row is inside one of the user's playlists. */
  playlistId?: string
  /** Offer "Not interested" (only where the track was recommended). */
  recommended?: boolean
}

export function TrackMenu({ track, playlistId, recommended }: Props) {
  const [open, setOpen] = useState(false)
  const [picking, setPicking] = useState(false)
  const root = useRef<HTMLDivElement>(null)
  const button = useRef<HTMLButtonElement>(null)
  const menu = useRef<HTMLDivElement>(null)
  const [place, setPlace] = useState<CSSProperties>({ visibility: 'hidden' })
  const player = usePlayer()
  const session = useSession()
  const navigate = useNavigate()

  useEffect(() => {
    if (!open) return
    const close = (event: MouseEvent | KeyboardEvent) => {
      const target = event.target as Node
      const outside = !root.current?.contains(target) && !menu.current?.contains(target)
      if (event instanceof KeyboardEvent ? event.key === 'Escape' : outside) {
        setOpen(false)
        setPicking(false)
      }
    }
    // The menu is fixed to the viewport, so it would drift off its button: close on scroll/resize.
    const dismiss = (event: Event) => {
      if (event.type === 'scroll' && menu.current?.contains(event.target as Node)) return
      setOpen(false)
      setPicking(false)
    }
    document.addEventListener('mousedown', close)
    document.addEventListener('keydown', close)
    window.addEventListener('scroll', dismiss, true)
    window.addEventListener('resize', dismiss)
    return () => {
      document.removeEventListener('mousedown', close)
      document.removeEventListener('keydown', close)
      window.removeEventListener('scroll', dismiss, true)
      window.removeEventListener('resize', dismiss)
    }
  }, [open])

  // Place under the button, right-aligned to it; flip above when there is no room below, and keep
  // it on screen horizontally.
  useLayoutEffect(() => {
    if (!open || !button.current || !menu.current) return
    const anchor = button.current.getBoundingClientRect()
    const { width, height } = menu.current.getBoundingClientRect()
    const gap = 4
    const margin = 8
    const below = anchor.bottom + gap
    const top = below + height > window.innerHeight - margin ? Math.max(margin, anchor.top - gap - height) : below
    const left = Math.min(Math.max(margin, anchor.right - width), window.innerWidth - width - margin)
    setPlace({ top, left })
  }, [open, picking, session.playlists.length])

  const done = () => {
    setOpen(false)
    setPicking(false)
  }

  return (
    <div className="menu-root" ref={root}>
      <button
        ref={button}
        className="icon-button ghost"
        aria-label={`More options for ${track.title}`}
        aria-expanded={open}
        onClick={(event) => {
          event.stopPropagation()
          setPlace({ visibility: 'hidden' })
          setOpen((o) => !o)
        }}
      >
        <Icon name="more" />
      </button>
      {open &&
        createPortal(
        <div className="menu" role="menu" ref={menu} style={place} onClick={(event) => event.stopPropagation()}>
          {!picking ? (
            <>
              <button role="menuitem" onClick={() => (player.playNext(track), done())}>Play next</button>
              <button role="menuitem" onClick={() => (player.addToQueue([track]), done())}>Add to queue</button>
              {session.user && (
                <button role="menuitem" onClick={() => setPicking(true)}>Add to playlist…</button>
              )}
              {playlistId && (
                <button role="menuitem" onClick={() => (session.removeFromPlaylist(playlistId, track.id), done())}>
                  Remove from this playlist
                </button>
              )}
              {track.channelId && (
                <button role="menuitem" onClick={() => (navigate(`/channel/${track.channelId}`), done())}>
                  Go to channel
                </button>
              )}
              {recommended && session.user && (
                <button
                  role="menuitem"
                  onClick={() => (session.markNotInterested(track, identify(track).displayArtist), done())}
                >
                  Not interested
                </button>
              )}
            </>
          ) : (
            <>
              <button
                role="menuitem"
                className="menu-strong"
                onClick={async () => {
                  done()
                  const title = await askText('New playlist', { value: identify(track).cleanTitle, action: 'Create' })
                  if (title) await session.createPlaylist(title, [track])
                }}
              >
                <Icon name="plus" size={16} /> New playlist
              </button>
              {session.playlists.map((playlist) => (
                <button role="menuitem" key={playlist.id} onClick={() => (session.addToPlaylist(playlist.id, [track]), done())}>
                  {playlist.title}
                </button>
              ))}
            </>
          )}
        </div>,
          document.body,
        )}
    </div>
  )
}
