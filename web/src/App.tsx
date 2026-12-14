import { useEffect } from 'react'
import { Route, Routes, useLocation } from 'react-router-dom'
import { BottomNav, Sidebar, TopBar } from './components/Chrome.tsx'
import { useCoverAccent } from './lib/coverHue.ts'
import { DialogHost } from './state/dialog.tsx'
import { NowPlaying, PlayerBar } from './components/Player.tsx'
import { Library, RemoteCollectionPage, UserPlaylistPage } from './pages/Collections.tsx'
import { WrappedPage } from './pages/Wrapped.tsx'
import { ChannelPage } from './pages/Artist.tsx'
import { MoodView } from './pages/Explore.tsx'
import { Home } from './pages/Home.tsx'
import { Search } from './pages/Search.tsx'
import { usePlayer } from './state/player.tsx'
import { Toaster } from './state/toast.tsx'

export function App() {
  const location = useLocation()
  const player = usePlayer()
  useCoverAccent(player.current?.id)

  // New page, top of the page — and close the mobile sheet if a link inside it was followed.
  useEffect(() => {
    document.querySelector('.main')?.scrollTo(0, 0)
  }, [location.pathname])

  return (
    <div className={`shell${player.current ? ' has-track' : ''}${player.expanded ? ' is-theatre' : ''}`}>
      <TopBar />
      <Sidebar />
      <main className="main">
        <Routes>
          <Route path="/" element={<Home />} />
          <Route path="/search" element={<Search />} />
          <Route path="/library" element={<Library />} />
          <Route path="/wrapped" element={<WrappedPage />} />
          <Route path="/playlist/:id" element={<UserPlaylistPage />} />
          <Route path="/yt-playlist/:id" element={<RemoteCollectionPage type="playlist" />} />
          <Route path="/channel/:id" element={<ChannelPage />} />
          <Route path="/artist/:id" element={<ChannelPage />} />
          <Route path="/mood/:params" element={<MoodView />} />
          <Route path="*" element={<div className="page"><p className="empty">Nothing lives at this address.</p></div>} />
        </Routes>
      </main>
      <NowPlaying />
      <PlayerBar />
      <BottomNav />
      <Toaster />
      <DialogHost />
    </div>
  )
}
