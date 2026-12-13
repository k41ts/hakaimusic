/** Shared between the API functions and the client. Mirrors the Android domain models. */

export interface Track {
  /** The YouTube video id — the same id the Android app stores, so playlists move both ways. */
  id: string
  title: string
  artist: string | null
  channelId: string | null
  thumbnailUrl: string | null
  durationMs: number | null
}

export interface PlaylistSummary {
  id: string
  title: string
  author: string | null
  thumbnailUrl: string | null
  trackCount: number | null
}

export interface ChannelSummary {
  id: string
  name: string
  avatarUrl: string | null
  subtitle: string | null
}

export type SearchResult =
  | { kind: 'track'; track: Track }
  | { kind: 'playlist'; playlist: PlaylistSummary }
  | { kind: 'channel'; channel: ChannelSummary }

export interface SearchPage {
  results: SearchResult[]
  continuation: string | null
}

export interface RemoteCollection {
  id: string
  title: string | null
  thumbnailUrl: string | null
  tracks: Track[]
  continuation: string | null
}

export type SearchFilter = 'all' | 'songs' | 'playlists' | 'channels'

export function resultId(result: SearchResult): string {
  switch (result.kind) {
    case 'track':
      return `t:${result.track.id}`
    case 'playlist':
      return `p:${result.playlist.id}`
    case 'channel':
      return `c:${result.channel.id}`
  }
}
