package com.hakai.music.presentation.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.recommendation.MetadataConfidence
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
            stageNames(track)
        }
    }
}

internal fun stageNames(track: Track): TrackNames {
    val identity = TrackMetadata.of(track)
    // A sped-up, live or cover upload is chosen for being that version, and shortening its title
    // hid which one it was: `right now - one direction | speed up` read as `speed up`. The upload's
    // own words stay, with whoever uploaded it, as on YouTube.
    if (identity.variant != null || SPED_UP.containsMatchIn(track.title)) {
        val credited = identity.displayArtist.takeIf { identity.confidence == MetadataConfidence.CREDITED }
        return TrackNames(track.title, credited ?: track.artist.orEmpty())
    }
    return displayNames(identity.cleanTitle, identity.displayArtist, track.artist)
}

/** Spellings of "sped up" that [TrackMetadata] does not count as a version. */
private val SPED_UP = Regex("""\b(?:speed\s*up|sped-?up|speed\s+version)\b""", RegexOption.IGNORE_CASE)

/**
 * Titles are split as `Artist - Title`, but plenty of uploads are `Title - Artist`:
 * `Andai Aku Bisa - Tulus, Erwin Gutawa Orchestra`, uploaded by `Erwin Gutawa Productions`. When
 * the side taken as the title names the uploader and the side taken as the artist does not, the
 * two are the other way round. Display only: the recommendation keys are left as they are.
 */
internal fun displayNames(title: String, artist: String?, uploader: String?): TrackNames {
    if (artist == null) return TrackNames(title, uploader.orEmpty())
    val words = uploader.orEmpty().significantWords()
    val swapped = words.isNotEmpty() &&
        title.significantWords().any { it in words } &&
        artist.significantWords().none { it in words }
    return if (swapped) TrackNames(artist, title) else TrackNames(title, artist)
}

private fun String.significantWords(): Set<String> =
    lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 4 && it !in NOISE }.toSet()

/** Words in channel names that say nothing about who sings. */
private val NOISE = setOf("official", "music", "records", "productions", "channel", "topic", "media", "entertainment", "vevo")
