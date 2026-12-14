package com.hakai.music.domain.model

/** An artist's page: what Spotify shows on one, read from the artist's YouTube Music page. */
data class ArtistPage(
    val id: String,
    val name: String,
    val photoUrl: String?,
    /** Wide picture for the top of the page, when the artist has one. */
    val bannerUrl: String?,
    /** "51.7M" */
    val monthlyListeners: String?,
    val subscribers: String?,
    val about: String?,
    /** "1,948,486,397 views" */
    val views: String?,
    val popular: List<PopularTrack>,
    /** Every song the page links to, for Play and Shuffle; the popular ones when there is no list. */
    val songs: List<Track>,
    val albums: List<ArtistRelease>,
    val singles: List<ArtistRelease>,
    val videos: List<Track>,
    val featuredOn: List<SearchResult.PlaylistResult>,
    val playlists: List<SearchResult.PlaylistResult>,
    val related: List<ArtistSummary>,
)

/** A song on an artist page, with how often it has been played ("274M plays"). */
data class PopularTrack(val track: Track, val plays: String?)

/** An album, single or EP. Opens as the YouTube playlist that holds its songs. */
data class ArtistRelease(
    val playlistId: String,
    val title: String,
    /** "Album", "Single" or "EP". */
    val kind: String,
    val year: String?,
    val thumbnailUrl: String?,
)

data class ArtistSummary(
    val id: String,
    val name: String,
    val photoUrl: String?,
)
