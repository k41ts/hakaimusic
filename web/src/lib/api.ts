import type { ArtistPage, ExplorePage, MoodPage, RemoteCollection, SearchFilter, SearchPage, Track } from './types.ts'

async function get<T>(params: Record<string, string | null | undefined>, signal?: AbortSignal): Promise<T> {
  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) if (value) query.set(key, value)
  const response = await fetch(`/api/yt?${query}`, { signal })
  if (!response.ok) throw new Error(`api ${params.op} ${response.status}`)
  return (await response.json()) as T
}

export const api = {
  search: (q: string, filter: SearchFilter, continuation?: string | null, signal?: AbortSignal) =>
    get<SearchPage>({ op: 'search', q, filter, continuation }, signal),
  suggest: (q: string, signal?: AbortSignal) => get<string[]>({ op: 'suggest', q }, signal),
  related: (id: string, signal?: AbortSignal) =>
    get<{ tracks: Track[]; continuation: string | null }>({ op: 'related', id }, signal),
  playlist: (id: string, continuation?: string | null) =>
    get<RemoteCollection>({ op: 'playlist', id, continuation }),
  artist: (id: string | null, name: string) => get<{ id: string | null; photoUrl: string | null }>({ op: 'artist', id, name }),
  explore: () => get<ExplorePage>({ op: 'explore' }),
  mood: (params: string) => get<MoodPage>({ op: 'mood', params }),
  lyrics: (id: string) => get<{ lyrics: { text: string; source: string | null } | null }>({ op: 'lyrics', id }),
  artistPage: (id: string) => get<{ artist: ArtistPage | null }>({ op: 'artistPage', id }),
  channel: (id: string, continuation?: string | null) =>
    get<RemoteCollection>({ op: 'channel', id, continuation }),
}
