package com.hakai.music.presentation.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.recommendation.TrackMetadata
import com.hakai.music.presentation.theme.HakaiTheme

/**
 * The names to show for a track. Stage shows the song's own name and singer, as the web app does:
 * `TULUS - Teh Hijau (Official Music Video)` by `Tulus` reads as `Teh Hijau` by `Tulus`. The other
 * themes keep the upload's title as it always was.
 */
data class TrackNames(val title: String, val artist: String)

@Composable
fun rememberTrackNames(track: Track): TrackNames {
    val stage = HakaiTheme.decor.stage
    return remember(track.id, track.title, track.artist, stage) {
        if (!stage) {
            TrackNames(track.title, track.artist.orEmpty())
        } else {
            val identity = TrackMetadata.of(track)
            TrackNames(identity.cleanTitle, identity.displayArtist ?: track.artist.orEmpty())
        }
    }
}
