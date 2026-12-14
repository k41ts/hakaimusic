package com.hakai.music.source.lyrics

import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.source.youtube.InnerTubeClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Words YouTube Music shows for a video, and who it says they come from ("Source: LyricFind"). */
data class VideoLyrics(val text: String, val source: String?)

/**
 * The lyrics YouTube Music shows on its own Lyrics tab.
 *
 * Unlike a lyrics database these belong to one video id, so nothing has to be matched: a song
 * titled only "Sanctuary" gets Sanctuary's words, not another song's of the same name. They are
 * plain text, not timed, so they are asked for only when no synced sheet was found.
 */
@Singleton
class YouTubeMusicLyrics @Inject constructor(
    private val client: InnerTubeClient,
) {

    /** Null when the video has no Lyrics tab, or when YouTube Music could not be reached. */
    suspend fun forVideo(videoId: String): VideoLyrics? = try {
        val next = client.music("next", buildJsonObject { put("videoId", videoId) })
        val browseId = findString(next, "browseId", { it.startsWith(LYRICS_PAGE_PREFIX) })
        browseId?.let { id ->
            val page = client.music("browse", buildJsonObject { put("browseId", id) })
            val shelf = findObject(page, "musicDescriptionShelfRenderer")
            val text = shelf?.let { runsText(it["description"]) }?.replace("\r", "")?.trim()
            text?.takeIf { it.isNotEmpty() }?.let { VideoLyrics(it, runsText(shelf["footer"])?.removePrefix("Source: ")) }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        HakaiLog.warn(LogArea.SEARCH, "YouTube Music lyrics failed", failure)
        null
    }

    private fun runsText(node: JsonElement?): String? =
        ((node as? JsonObject)?.get("runs") as? JsonArray)
            ?.filterIsInstance<JsonObject>()
            ?.joinToString("") { (it["text"] as? JsonPrimitive)?.content.orEmpty() }
            ?.ifBlank { null }

    private fun findString(node: JsonElement?, key: String, accept: (String) -> Boolean, depth: Int = 0): String? {
        if (depth > MAX_DEPTH) return null
        return when (node) {
            is JsonObject -> (node[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(accept)
                ?: node.values.firstNotNullOfOrNull { findString(it, key, accept, depth + 1) }
            is JsonArray -> node.firstNotNullOfOrNull { findString(it, key, accept, depth + 1) }
            else -> null
        }
    }

    private fun findObject(node: JsonElement?, key: String, depth: Int = 0): JsonObject? {
        if (depth > MAX_DEPTH) return null
        return when (node) {
            is JsonObject -> node[key] as? JsonObject ?: node.values.firstNotNullOfOrNull { findObject(it, key, depth + 1) }
            is JsonArray -> node.firstNotNullOfOrNull { findObject(it, key, depth + 1) }
            else -> null
        }
    }

    private companion object {
        const val LYRICS_PAGE_PREFIX = "MPLY"
        const val MAX_DEPTH = 40
    }
}
