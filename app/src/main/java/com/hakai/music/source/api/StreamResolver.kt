package com.hakai.music.source.api

/**
 * Resolves a track id into a directly playable stream. Playback and downloads share this
 * abstraction so a single resolver implementation serves both pipelines.
 */
interface StreamResolver {

    suspend fun resolve(trackId: String, purpose: ResolvePurpose): ResolvedStream

    /**
     * Forgets any URL remembered for this track, because the server just refused it.
     *
     * A stream URL is tied to the connection that asked for it, so a phone moving from Wi-Fi to
     * mobile data is refused mid-song by a URL that has hours left on its own clock. Without this
     * the next resolve hands the same dead URL straight back.
     */
    suspend fun invalidate(trackId: String)
}

enum class ResolvePurpose {
    PLAYBACK,
    DOWNLOAD,
}

data class ResolvedStream(
    val url: String,
    val mimeType: String,
    val itag: Int?,
    val contentLength: Long?,
    val bitrate: Int?,
    val expiresAtMillis: Long?,
    val requiresProxyHeaders: Map<String, String>,
) {
    fun isExpired(nowMillis: Long): Boolean = expiresAtMillis != null && nowMillis >= expiresAtMillis
}
