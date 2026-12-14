import { useEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { Icon } from '../components/Icon.tsx'
import { CollectionCard, Shelf } from '../components/Shelf.tsx'
import { TrackList } from '../components/TrackRow.tsx'
import { api } from '../lib/api.ts'
import type { ChannelSummary, SearchFilter, SearchResult, Track } from '../lib/types.ts'
import { resultId } from '../lib/types.ts'

const FILTERS: { id: SearchFilter; label: string }[] = [
  { id: 'all', label: 'All' },
  { id: 'songs', label: 'Songs' },
  { id: 'playlists', label: 'Playlists' },
  { id: 'channels', label: 'Artists' },
]

const looseName = (name: string) => name.toLowerCase().normalize('NFKC').replace(/[^\p{L}\p{N}]+/gu, '')

/**
 * Artists before other channels, and each artist once: YouTube lists an artist's own channel and
 * the "- Topic" channel it makes for their releases, and both open the same artist page.
 */
function artistsFirst(channels: ChannelSummary[]): ChannelSummary[] {
  const seen = new Set<string>()
  const artists = channels.filter((c) => {
    if (!c.isArtist) return false
    const key = looseName(c.name)
    if (seen.has(key)) return false
    seen.add(key)
    return true
  })
  return [...artists, ...channels.filter((c) => !c.isArtist)]
}

export function Search() {
  const [params, setParams] = useSearchParams()
  const q = params.get('q') ?? ''
  const filter = (params.get('f') as SearchFilter) || 'all'
  const [text, setText] = useState(q)
  const [suggestions, setSuggestions] = useState<string[]>([])
  const [focused, setFocused] = useState(false)
  const [results, setResults] = useState<SearchResult[]>([])
  const [continuation, setContinuation] = useState<string | null>(null)
  const [status, setStatus] = useState<'idle' | 'loading' | 'error' | 'done'>('idle')
  const [loadingMore, setLoadingMore] = useState(false)
  const input = useRef<HTMLInputElement>(null)

  useEffect(() => setText(q), [q])
  useEffect(() => {
    if (!q) input.current?.focus()
  }, [q])

  // Suggestions, debounced.
  useEffect(() => {
    const term = text.trim()
    if (!focused || term.length < 2 || term === q) {
      setSuggestions([])
      return
    }
    const controller = new AbortController()
    const timer = setTimeout(() => {
      api.suggest(term, controller.signal).then((s) => setSuggestions(s.slice(0, 7)), () => undefined)
    }, 180)
    return () => {
      clearTimeout(timer)
      controller.abort()
    }
  }, [text, focused, q])

  useEffect(() => {
    if (!q) {
      setStatus('idle')
      setResults([])
      return
    }
    const controller = new AbortController()
    setStatus('loading')
    api
      .search(q, filter, null, controller.signal)
      .then((page) => {
        setResults(page.results)
        setContinuation(page.continuation)
        setStatus('done')
      })
      .catch(() => !controller.signal.aborted && setStatus('error'))
    return () => controller.abort()
  }, [q, filter])

  const submit = (term: string) => {
    const value = term.trim()
    if (!value) return
    setSuggestions([])
    input.current?.blur()
    setParams({ q: value, ...(filter !== 'all' ? { f: filter } : {}) })
  }

  const loadMore = async () => {
    if (!continuation) return
    setLoadingMore(true)
    try {
      const page = await api.search(q, filter, continuation)
      setResults((prev) => {
        const seen = new Set(prev.map(resultId))
        return [...prev, ...page.results.filter((r) => !seen.has(resultId(r)))]
      })
      setContinuation(page.continuation)
    } finally {
      setLoadingMore(false)
    }
  }

  const tracks: Track[] = results.flatMap((r) => (r.kind === 'track' ? [r.track] : []))
  const playlists = results.flatMap((r) => (r.kind === 'playlist' ? [r.playlist] : []))
  const channels = artistsFirst(results.flatMap((r) => (r.kind === 'channel' ? [r.channel] : [])))

  return (
    <div className="page search">
      <h1 className="sr-only">Search</h1>
      <form
        className="search-box"
        role="search"
        onSubmit={(event) => {
          event.preventDefault()
          submit(text)
        }}
      >
        <Icon name="search" />
        <input
          ref={input}
          data-search-field
          type="search"
          value={text}
          placeholder="Songs, artists, playlists"
          aria-label="Search"
          enterKeyHint="search"
          autoComplete="off"
          onChange={(event) => setText(event.target.value)}
          onFocus={() => setFocused(true)}
          onBlur={() => setTimeout(() => setFocused(false), 150)}
        />
        {text && (
          <button type="button" className="icon-button ghost" aria-label="Clear" onClick={() => (setText(''), input.current?.focus())}>
            <Icon name="close" size={18} />
          </button>
        )}
        {suggestions.length > 0 && (
          <ul className="suggestions" role="listbox">
            {suggestions.map((s) => (
              <li key={s}>
                <button type="button" onMouseDown={(e) => e.preventDefault()} onClick={() => submit(s)}>
                  <Icon name="search" size={16} />
                  {s}
                </button>
              </li>
            ))}
          </ul>
        )}
      </form>

      {q && (
        <div className="chips" role="tablist" aria-label="Filter results">
          {FILTERS.map((f) => (
            <button
              key={f.id}
              role="tab"
              aria-selected={filter === f.id}
              className="chip"
              onClick={() => setParams({ q, ...(f.id !== 'all' ? { f: f.id } : {}) })}
            >
              {f.label}
            </button>
          ))}
        </div>
      )}

      {status === 'idle' && <p className="empty">Find a song, an artist or a playlist. Results come straight from YouTube.</p>}
      {status === 'loading' && <div className="loading-rows" aria-label="Loading">{Array.from({ length: 8 }, (_, i) => <div key={i} className="skeleton skeleton-row" />)}</div>}
      {status === 'error' && (
        <p className="empty">
          Search didn't come back. Check your connection, then{' '}
          <button className="link" onClick={() => setParams(new URLSearchParams(params))}>
            try again
          </button>
          .
        </p>
      )}
      {status === 'done' && results.length === 0 && <p className="empty">Nothing found for “{q}”. Try fewer words.</p>}

      {status === 'done' && (
        <>
          {channels.length > 0 && (
            <Shelf title="Artists and channels">
              {channels.map((c) => (
                <CollectionCard
                  key={c.id}
                  to={`/channel/${c.id}`}
                  title={c.name}
                  subtitle={c.isArtist ? 'Artist' : ['Channel', c.subtitle].filter(Boolean).join(' • ')}
                  image={c.avatarUrl}
                  round
                />
              ))}
            </Shelf>
          )}
          {tracks.length > 0 && (
            <section className="section">
              <h2>Songs</h2>
              <TrackList tracks={tracks} radio />
            </section>
          )}
          {playlists.length > 0 && (
            <Shelf title="Playlists">
              {playlists.map((p) => (
                <CollectionCard
                  key={p.id}
                  to={`/yt-playlist/${p.id}`}
                  title={p.title}
                  subtitle={[p.author, p.trackCount ? `${p.trackCount} songs` : null].filter(Boolean).join(', ')}
                  image={p.thumbnailUrl}
                />
              ))}
            </Shelf>
          )}
          {continuation && (
            <button className="button load-more" onClick={loadMore} disabled={loadingMore}>
              {loadingMore ? 'Loading…' : 'Show more results'}
            </button>
          )}
        </>
      )}
    </div>
  )
}
