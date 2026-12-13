import { NavLink, Link } from 'react-router-dom'
import { useSession } from '../state/session.tsx'
import { Icon, type IconName } from './Icon.tsx'

const NAV: { to: string; label: string; icon: IconName }[] = [
  { to: '/', label: 'Home', icon: 'home' },
  { to: '/search', label: 'Search', icon: 'search' },
  { to: '/library', label: 'Library', icon: 'library' },
]

export function Sidebar() {
  const session = useSession()
  return (
    <nav className="sidebar" aria-label="Main">
      <Link to="/" className="wordmark">
        HAKAI
      </Link>
      <ul className="side-nav">
        {NAV.map((item) => (
          <li key={item.to}>
            <NavLink to={item.to} end={item.to === '/'}>
              <Icon name={item.icon} size={22} />
              {item.label}
            </NavLink>
          </li>
        ))}
      </ul>
      <div className="side-playlists">
        <div className="side-head">
          <span>Playlists</span>
          {session.user && (
            <button
              className="icon-button ghost"
              aria-label="New playlist"
              onClick={async () => {
                const title = window.prompt('Playlist name', 'New playlist')
                if (title) await session.createPlaylist(title)
              }}
            >
              <Icon name="plus" size={18} />
            </button>
          )}
        </div>
        {!session.user ? (
          <p className="side-note">
            {session.configured ? 'Sign in to keep playlists — the same ones as on your phone.' : 'Accounts are not set up on this build.'}
          </p>
        ) : session.playlists.length === 0 ? (
          <p className="side-note">No playlists yet. Use ⋯ on any song to start one.</p>
        ) : (
          <ul>
            {session.playlists.map((playlist) => (
              <li key={playlist.id}>
                <NavLink to={`/playlist/${playlist.id}`}>
                  <span className="side-pl-title">{playlist.title}</span>
                  <span className="side-pl-count">{playlist.tracks.length}</span>
                </NavLink>
              </li>
            ))}
          </ul>
        )}
      </div>
    </nav>
  )
}

export function BottomNav() {
  return (
    <nav className="bottom-nav" aria-label="Main">
      {NAV.map((item) => (
        <NavLink key={item.to} to={item.to} end={item.to === '/'}>
          <Icon name={item.icon} size={24} />
          <span>{item.label}</span>
        </NavLink>
      ))}
    </nav>
  )
}
