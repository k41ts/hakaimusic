import { useEffect, useState } from 'react'
import { Link, NavLink, useLocation, useNavigate } from 'react-router-dom'
import { askText } from '../state/dialog.tsx'
import { usePlayer, type Panel } from '../state/player.tsx'
import { useSession } from '../state/session.tsx'
import { Icon, type IconName } from './Icon.tsx'
import { Cover } from './Cover.tsx'
import type { Track } from '../lib/types.ts'

const NAV: { to: string; label: string; icon: IconName }[] = [
  { to: '/', label: 'Home', icon: 'home' },
  { to: '/search', label: 'Search', icon: 'search' },
  { to: '/library', label: 'Library', icon: 'library' },
  { to: '/wrapped', label: 'Wrapped', icon: 'wrapped' },
]

export async function newPlaylist(create: (title: string) => Promise<unknown>) {
  const title = await askText('New playlist', { value: 'New playlist', action: 'Create' })
  if (title) await create(title)
}

/** Up to four covers of a playlist as one small square, the way the phone app shows it. */
export function Mosaic({ tracks, size }: { tracks: Track[]; size: number }) {
  const covers = tracks.slice(0, tracks.length >= 4 ? 4 : 1)
  return (
    <span className={`mosaic${covers.length === 4 ? ' is-four' : ''}`} style={{ width: size, height: size }} aria-hidden>
      {covers.length === 0 ? (
        <Icon name="library" size={Math.round(size / 2.2)} />
      ) : (
        covers.map((track) => <Cover key={track.id} track={track} />)
      )}
    </span>
  )
}

export function Sidebar() {
  const session = useSession()
  return (
    <nav className="sidebar" aria-label="Main">
      <ul className="side-nav">
        {NAV.map((item) => (
          <li key={item.to}>
            <NavLink to={item.to} end={item.to === '/'}>
              <Icon name={item.icon} size={18} />
              {item.label}
            </NavLink>
          </li>
        ))}
      </ul>

      <div className="side-group">
        <div className="side-head">
          <span>Your playlists</span>
          {session.user && (
            <button className="icon-button small" aria-label="New playlist" onClick={() => newPlaylist(session.createPlaylist)}>
              <Icon name="plus" size={16} />
            </button>
          )}
        </div>
        {!session.user ? (
          <p className="side-note">
            {session.configured ? 'Sign in and the playlists from your phone appear here.' : 'Accounts are not set up on this build.'}
          </p>
        ) : session.playlists.length === 0 ? (
          <p className="side-note">No playlists yet. Add a song to one from its ⋯ menu.</p>
        ) : (
          <ul className="side-playlists">
            {session.playlists.map((playlist) => (
              <li key={playlist.id}>
                <NavLink to={`/playlist/${playlist.id}`}>
                  <Mosaic tracks={playlist.tracks} size={36} />
                  <span className="side-pl-text">
                    <span className="side-pl-title">{playlist.title}</span>
                    <span className="side-pl-count">{playlist.tracks.length} {playlist.tracks.length === 1 ? 'song' : 'songs'}</span>
                  </span>
                </NavLink>
              </li>
            ))}
          </ul>
        )}
      </div>
    </nav>
  )
}

function Account() {
  const session = useSession()
  if (!session.configured || session.loading) return null
  if (!session.user) {
    return (
      <button className="button primary" onClick={session.signIn}>
        Sign in
      </button>
    )
  }
  return (
    <Link to="/library" className="account-chip" aria-label={`Library and account, signed in as ${session.user.displayName ?? 'you'}`}>
      {session.user.photoURL ? <img src={session.user.photoURL} alt="" referrerPolicy="no-referrer" /> : <Icon name="user" size={18} />}
      <span>{session.user.displayName?.split(' ')[0] ?? 'Account'}</span>
    </Link>
  )
}

const MOD = /Mac|iPhone|iPad/.test(navigator.platform) ? 'Meta' : 'Control'

/** Ctrl+K (⌘K on a Mac), or "/" outside a text field, jumps to whichever search field is on screen. */
function useSearchShortcut() {
  const player = usePlayer()
  const { setExpanded } = player
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      const typing = (event.target as HTMLElement).closest('input, textarea, [contenteditable="true"]')
      const combo = event.key.toLowerCase() === 'k' && (MOD === 'Meta' ? event.metaKey : event.ctrlKey)
      if (!combo && !(event.key === '/' && !typing)) return
      const field = document.querySelector<HTMLInputElement>('[data-search-field]')
      if (!field) return
      event.preventDefault()
      setExpanded(false)
      field.focus()
      field.select()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [setExpanded])
}

/** Lyrics and queue, one click from anywhere, the way Spotify keeps them by the player. */
function PanelButtons() {
  const player = usePlayer()
  if (!player.current) return null
  const button = (panel: Panel, icon: IconName, label: string) => {
    const on = player.expanded && player.panel === panel
    return (
      <button className={`icon-button${on ? ' is-on' : ''}`} aria-label={label} aria-pressed={on} title={label} onClick={() => player.togglePanel(panel)}>
        <Icon name={icon} size={18} />
      </button>
    )
  }
  return (
    <div className="top-panels">
      {button('lyrics', 'mic', 'Lyrics')}
      {button('up-next', 'queue', 'Queue')}
    </div>
  )
}

function QuickSearch() {
  const navigate = useNavigate()
  const [text, setText] = useState('')
  return (
    <form
      className="top-search"
      role="search"
      onSubmit={(e) => {
        e.preventDefault()
        const q = text.trim()
        navigate(q ? `/search?q=${encodeURIComponent(q)}` : '/search')
        setText('')
      }}
    >
      <Icon name="search" size={16} />
      <input
        data-search-field
        value={text}
        onChange={(e) => setText(e.target.value)}
        onKeyDown={(e) => e.key === 'Escape' && e.currentTarget.blur()}
        placeholder="Search songs, artists, playlists"
        aria-label="Search"
        aria-keyshortcuts={`${MOD}+K`}
      />
      <kbd className="top-search-key" aria-hidden>{MOD === 'Meta' ? '⌘' : 'Ctrl'} K</kbd>
    </form>
  )
}

export function TopBar() {
  const navigate = useNavigate()
  const location = useLocation()
  useSearchShortcut()
  return (
    <header className="top-bar">
      <Link to="/" className="wordmark top-wordmark" aria-label="HakaiMusic home">
        HAKAI
      </Link>
      <div className="top-history">
        <button className="icon-button" aria-label="Back" onClick={() => navigate(-1)}>
          <Icon name="back" size={18} />
        </button>
        <button className="icon-button" aria-label="Forward" onClick={() => navigate(1)}>
          <Icon name="forward" size={18} />
        </button>
      </div>
      {location.pathname !== '/search' && <QuickSearch />}
      <div className="top-account">
        <PanelButtons />
        <Account />
      </div>
    </header>
  )
}

export function BottomNav() {
  return (
    <nav className="bottom-nav" aria-label="Main">
      {NAV.map((item) => (
        <NavLink key={item.to} to={item.to} end={item.to === '/'}>
          <Icon name={item.icon} size={22} />
          <span>{item.label}</span>
        </NavLink>
      ))}
    </nav>
  )
}
