package com.hakai.music.core.config

import kotlinx.serialization.Serializable

@Serializable
data class AppConfig(
    val version: Int,
    val bridgeScriptVersion: Int,
    val bridgeScriptUrl: String? = null,
    val bridgeScriptSha256: String? = null,
    val preferredItags: List<Int> = emptyList(),
    val playbackEnabled: Boolean = true,
    val downloadEnabled: Boolean = true,
    val requestTimeoutMs: Long = 20_000L,
    val notice: String? = null,
) {

    /**
     * Remote data is untrusted input. Anything that fails these checks is discarded in favour of the
     * previous good config, so a malformed or hostile payload cannot disable or redirect the app.
     */
    fun isValid(): Boolean {
        if (version < 1 || bridgeScriptVersion < 1) return false
        if (requestTimeoutMs !in MIN_TIMEOUT_MS..MAX_TIMEOUT_MS) return false
        if (preferredItags.any { it <= 0 }) return false
        val url = bridgeScriptUrl
        if (url != null) {
            if (!url.startsWith("https://")) return false
            // A script without a declared hash can never be verified, so it is never accepted.
            if (bridgeScriptSha256?.matches(SHA256_PATTERN) != true) return false
        }
        if (notice != null && notice.length > MAX_NOTICE_LENGTH) return false
        return true
    }

    companion object {
        /** Baked-in default so a cold, offline first start still has a working configuration. */
        val DEFAULT = AppConfig(
            version = 1,
            bridgeScriptVersion = 1,
            bridgeScriptUrl = null,
            bridgeScriptSha256 = null,
            preferredItags = listOf(251, 141, 140, 139),
            playbackEnabled = true,
            downloadEnabled = true,
            requestTimeoutMs = 20_000L,
            notice = null,
        )

        private const val MIN_TIMEOUT_MS = 1_000L
        private const val MAX_TIMEOUT_MS = 120_000L
        private const val MAX_NOTICE_LENGTH = 500
        private val SHA256_PATTERN = Regex("^[a-fA-F0-9]{64}$")
    }
}
