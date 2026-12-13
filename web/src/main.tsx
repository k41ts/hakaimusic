import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter } from 'react-router-dom'
import { App } from './App.tsx'
import { PlayerProvider } from './state/player.tsx'
import { SessionProvider } from './state/session.tsx'
import '@fontsource-variable/inter'
import './styles.css'

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <BrowserRouter>
      <SessionProvider>
        <PlayerProvider>
          <App />
        </PlayerProvider>
      </SessionProvider>
    </BrowserRouter>
  </StrictMode>,
)
