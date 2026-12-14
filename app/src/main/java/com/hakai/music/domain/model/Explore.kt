package com.hakai.music.domain.model

/** A mood or genre YouTube Music curates playlists for; opens with its [params]. */
data class Mood(
    val title: String,
    val params: String,
    /** The stripe colour YouTube Music gives it, 0xRRGGBB, when it gives one. */
    val color: Long?,
)

/** What Search shows before anything is typed: Spotify's "Browse all". The web app shows the same. */
data class ExplorePage(
    val trending: List<Track>,
    val newReleases: List<ArtistRelease>,
    val topArtists: List<ArtistSummary>,
    val charts: List<SearchResult.PlaylistResult>,
    val moods: List<Mood>,
)

data class MoodSection(val title: String, val playlists: List<SearchResult.PlaylistResult>)

data class MoodPage(val title: String, val sections: List<MoodSection>)
