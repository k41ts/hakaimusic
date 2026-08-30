package com.hakai.music.source.api

/**
 * Resolves a track id into a directly playable stream. Playback and downloads share this
 * abstraction so a single resolver implementation serves both pipelines.
 */
interface StreamResolver {

    suspend fun resolve(trackId: String, purpose: ResolvePurpose): ResolvedStream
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
