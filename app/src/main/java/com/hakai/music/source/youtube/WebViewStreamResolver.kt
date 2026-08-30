package com.hakai.music.source.youtube

import com.hakai.music.core.config.UserPreferences
import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.util.Clock
import com.hakai.music.playback.bridge.BridgeCommand
import com.hakai.music.playback.bridge.BridgeEvent
import com.hakai.music.playback.bridge.YouTubeWebViewHost
import com.hakai.music.source.api.ResolvePurpose
import com.hakai.music.source.api.ResolvedStream
import com.hakai.music.source.api.StreamResolver
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Resolves stream URLs by asking the embedded YouTube player for its own player response.
 *
 * This mirrors the strategy the reference app uses (see `docs/reference/playback.md`): the page has
 * already applied the signature and `n` transforms, so the URLs it reports are directly playable and
 * we never reimplement a cipher that changes without notice.
 */
@Singleton
class WebViewStreamResolver @Inject constructor(
    private val host: YouTubeWebViewHost,
    private val preferences: UserPreferences,
    private val clock: Clock,
) : StreamResolver {

    private val lock = Mutex()
    private val cache = LinkedHashMap<String, ResolvedStream>()

    override suspend fun resolve(trackId: String, purpose: ResolvePurpose): ResolvedStream {
        require(trackId.length == VIDEO_ID_LENGTH) { "not a YouTube video id" }

        lock.withLock {
            cache[trackId]?.let { cached ->
                if (!cached.isExpired(clock.nowMillis() + EXPIRY_GUARD_MS)) return cached
                cache.remove(trackId)
            }
        }

        host.ensureStarted(trackId)
        val response = try {
            withTimeout(RESOLVE_TIMEOUT_MS) {
                host.send(BridgeCommand.RequestPlayerResponse(host.currentSessionId, trackId))
                host.events
                    .filterIsInstance<BridgeEvent.PlayerResponse>()
                    .first { it.videoId == trackId }
                    .payload
            }
        } catch (timeout: TimeoutCancellationException) {
            HakaiLog.warn(LogArea.RESOLVE, "player response timed out", timeout)
            throw AppException(AppError.ResolverBroken)
        }

        PlayerResponseParser.playabilityError(response)?.let { throw AppException(it) }

        val preferHighQuality = preferences.settings.firstOrNull()?.preferHighQualityAudio ?: true
        val format = PlayerResponseParser
            .pickAudioFormat(PlayerResponseParser.formats(response), preferHighQuality)
            ?: throw AppException(
                if (purpose == ResolvePurpose.DOWNLOAD) {
                    AppError.DownloadUnavailable
                } else {
                    AppError.PlaybackUnavailable
                },
            )

        val resolved = ResolvedStream(
            url = format.url,
            mimeType = format.mimeType.substringBefore(';').ifBlank { "audio/mp4" },
            itag = format.itag,
            contentLength = format.contentLength,
            bitrate = format.bitrate,
            expiresAtMillis = expiryFromUrl(format.url),
            requiresProxyHeaders = emptyMap(),
        )

        lock.withLock {
            if (cache.size >= CACHE_ENTRIES) cache.remove(cache.keys.first())
            cache[trackId] = resolved
        }
        HakaiLog.debug(LogArea.RESOLVE) { "resolved itag=${resolved.itag} for a track" }
        return resolved
    }

    /**
     * Stream URLs carry their own `expire` query parameter in seconds. Reading it lets us drop a
     * cached URL before the player hits a 403 on it.
     */
    private fun expiryFromUrl(url: String): Long? =
        Regex("[?&]expire=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000L)

    private companion object {
        const val VIDEO_ID_LENGTH = 11
        const val RESOLVE_TIMEOUT_MS = 20_000L
        const val EXPIRY_GUARD_MS = 60_000L
        const val CACHE_ENTRIES = 32
    }
}
