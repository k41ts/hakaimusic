package com.hakai.music.source.youtube

import com.hakai.music.core.error.AppError
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** One playable format taken out of a player response. */
data class StreamFormat(
    val url: String,
    val itag: Int?,
    val mimeType: String,
    val bitrate: Int?,
    val contentLength: Long?,
    val audioOnly: Boolean,
)

object PlayerResponseParser {

    /**
     * Maps `playabilityStatus` onto our error model. Returns null when the video is playable.
     *
     * The reason text is inspected only to separate geo from age restriction — YouTube reports both
     * with status `UNPLAYABLE`, and telling them apart is what lets the UI say something useful.
     */
    fun playabilityError(response: JsonObject): AppError? {
        val status = response["playabilityStatus"]?.jsonObject ?: return null
        val code = status["status"]?.jsonPrimitive?.contentOrNullSafe() ?: return null
        val reason = buildString {
            status["reason"]?.jsonPrimitive?.contentOrNullSafe()?.let { append(it) }
            status["errorScreen"]?.jsonObject?.let { append(' ').append(it.toString()) }
        }.lowercase()

        return when (code.uppercase()) {
            "OK" -> null
            // "Sign in to confirm you're not a bot" is attestation, not age gating. Calling it an
            // age restriction tells the user something false about their own account, and it hides
            // the real reason: a client that cannot mint a PoToken was refused.
            "LOGIN_REQUIRED" -> when {
                "bot" in reason -> AppError.PlaybackUnavailable
                "age" in reason || "sign in to confirm" in reason -> AppError.AgeRestricted
                else -> AppError.PlaybackUnavailable
            }

            "AGE_VERIFICATION_REQUIRED", "AGE_CHECK_REQUIRED" -> AppError.AgeRestricted
            "UNPLAYABLE" -> when {
                "country" in reason || "region" in reason -> AppError.GeoRestricted
                "age" in reason -> AppError.AgeRestricted
                else -> AppError.PlaybackUnavailable
            }

            "ERROR" -> AppError.NotFound
            else -> AppError.PlaybackUnavailable
        }
    }

    /**
     * Collects formats that carry a direct `url`. Formats that only expose `signatureCipher` are
     * skipped on purpose: deciphering them here would duplicate work the embedded player already
     * did, and a half-working cipher is worse than falling through to the WebView engine.
     */
    fun formats(response: JsonObject): List<StreamFormat> {
        val streaming = response["streamingData"]?.jsonObject ?: return emptyList()
        val groups = listOfNotNull(
            streaming["adaptiveFormats"]?.jsonArray,
            streaming["formats"]?.jsonArray,
        )
        return groups.flatMap { array ->
            array.mapNotNull { element ->
                val format = element.jsonObject
                val url = format["url"]?.jsonPrimitive?.contentOrNullSafe() ?: return@mapNotNull null
                val mimeType = format["mimeType"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
                StreamFormat(
                    url = url,
                    itag = format["itag"]?.jsonPrimitive?.longOrNull?.toInt(),
                    mimeType = mimeType,
                    bitrate = format["bitrate"]?.jsonPrimitive?.longOrNull?.toInt(),
                    contentLength = format["contentLength"]?.jsonPrimitive?.contentOrNullSafe()?.toLongOrNull(),
                    audioOnly = mimeType.startsWith("audio/"),
                )
            }
        }
    }

    /**
     * Audio-only first, because this is a music client and a video stream would waste bandwidth and
     * battery. A progressive format is the fallback so a track still plays when the adaptive audio
     * list is empty.
     */
    fun pickAudioFormat(formats: List<StreamFormat>, preferHighQuality: Boolean): StreamFormat? {
        val audio = formats.filter { it.audioOnly }
        val pool = audio.ifEmpty { formats }
        if (pool.isEmpty()) return null
        return if (preferHighQuality) {
            pool.maxByOrNull { it.bitrate ?: 0 }
        } else {
            pool.minByOrNull { it.bitrate ?: Int.MAX_VALUE }
        }
    }

    /**
     * AAC in an MP4 container when there is one: a saved file is opened by other music apps too,
     * and Opus in WebM is something several of them, and Android's own media library, treat as video.
     */
    fun pickDownloadFormat(formats: List<StreamFormat>, preferHighQuality: Boolean): StreamFormat? =
        pickAudioFormat(formats.filter { it.audioOnly && it.mimeType.startsWith("audio/mp4") }, preferHighQuality)
            ?: pickAudioFormat(formats, preferHighQuality)

    /**
     * How much louder than YouTube's own reference level this upload is, in dB, or null when the
     * response does not say.
     *
     * `perceptualLoudnessDb` is preferred where present: it is the same measurement expressed
     * against the level YouTube actually targets on playback, which is what a normaliser wants.
     */
    fun loudnessDb(response: JsonObject): Double? {
        val audio = response["playerConfig"]?.jsonObject?.get("audioConfig")?.jsonObject ?: return null
        val value = audio["perceptualLoudnessDb"] ?: audio["loudnessDb"] ?: return null
        return value.jsonPrimitive.doubleOrNull?.takeIf { it.isFinite() }
    }

    /**
     * Whether this response describes something with no finite file to hand ExoPlayer or a download.
     *
     * `isLiveContent` alone is not that signal: it stays true forever on anything that was once a
     * premiere or a stream, which is most of a music catalogue. Treating it as authoritative threw
     * away perfectly downloadable responses before their formats were even read. Only a stream that
     * is live *now*, or one that offers nothing playable, is genuinely live for our purposes.
     */
    fun isLive(response: JsonObject): Boolean {
        val details = response["videoDetails"]?.jsonObject
        if (details?.get("isLive")?.jsonPrimitive?.booleanOrNull == true) return true
        val wasLive = details?.get("isLiveContent")?.jsonPrimitive?.booleanOrNull == true
        return wasLive && formats(response).isEmpty()
    }
}

/** `jsonPrimitive.content` throws on a JSON null; this keeps parsing total. */
private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
    if (this is kotlinx.serialization.json.JsonNull) null else content.takeIf { it.isNotEmpty() }
