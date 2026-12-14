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
  /** An artist's official channel or the "- Topic" channel YouTube makes for their releases. */
  isArtist: boolean
}

/** A song on an artist page, with how often it has been played ("274M plays"). */
export interface PopularTrack extends Track {
  plays: string | null
}

/** An album, single or EP. Opens as the YouTube playlist that holds its songs. */
export interface ArtistRelease {
  playlistId: string
  title: string
  /** "Album", "Single" or "EP". */
  kind: string
  year: string | null
  thumbnailUrl: string | null
}

export interface ArtistSummary {
  id: string
  name: string
  photoUrl: string | null
  /** "1.93M monthly audience" */
  audience: string | null
}

export interface ArtistPage {
  id: string
  name: string
  photoUrl: string | null
  /** Wide picture for the top of the page, when the artist has one. */
  bannerUrl: string | null
  monthlyListeners: string | null
  subscribers: string | null
  about: string | null
  views: string | null
  popular: PopularTrack[]
  /** Every song the page links to, for Play and Shuffle; the popular ones when there is no list. */
  songs: Track[]
  albums: ArtistRelease[]
  singles: ArtistRelease[]
  videos: Track[]
  featuredOn: PlaylistSummary[]
  playlists: PlaylistSummary[]
  related: ArtistSummary[]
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

/** A mood or genre YouTube Music curates playlists for; opens with its params. */
export interface Mood {
  title: string
  params: string
  /** The stripe colour YouTube Music gives it, as #rrggbb, when it gives one. */
  color: string | null
}

/** What Search shows before anything is typed: Spotify's "Browse all". */
export interface ExplorePage {
  trending: Track[]
  newReleases: ArtistRelease[]
  topArtists: ArtistSummary[]
  charts: PlaylistSummary[]
  moods: Mood[]
}

export interface MoodPage {
  title: string
  sections: { title: string; playlists: PlaylistSummary[] }[]
}
