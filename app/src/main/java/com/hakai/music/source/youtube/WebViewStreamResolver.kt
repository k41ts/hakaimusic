package com.hakai.music.source.youtube

import com.hakai.music.core.config.UserPreferences
import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.logging.PlaybackTrace
import com.hakai.music.playback.loudness.TrackLoudness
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
import kotlinx.coroutines.flow.onSubscription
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

    /**
     * The page hosts exactly one player, so two resolves in flight would fight over it. Serialising
     * them costs nothing here: the queue resolves items one at a time as they open.
     */
    private val resolveLock = Mutex()
    private val cache = LinkedHashMap<String, ResolvedStream>()

    /**
     * Tracks whose player response carried no directly playable URL.
     *
     * Without this the player retries the source several times before surfacing an error, and each
     * retry pays for another full page round trip. Remembering the verdict lets [PlayerManager]
     * hand the track to the WebView engine in one step instead of four.
     */
    private val withoutDirectUrl = LinkedHashSet<String>()

    override suspend fun resolve(trackId: String, purpose: ResolvePurpose): ResolvedStream =
        resolveLock.withLock { resolveExclusively(trackId, purpose) }

    override suspend fun invalidate(trackId: String) {
        lock.withLock { cache.remove(trackId) }
    }

    private suspend fun resolveExclusively(trackId: String, purpose: ResolvePurpose): ResolvedStream {
        require(trackId.length == VIDEO_ID_LENGTH) { "not a YouTube video id" }
        PlaybackTrace.log(PlaybackTrace.Stage.RESOLVE_REQUEST, trackId, "purpose=$purpose")

        lock.withLock {
            if (trackId in withoutDirectUrl) {
                PlaybackTrace.log(
                    PlaybackTrace.Stage.RESOLVE_FAILED,
                    trackId,
                    "known cipher-only track, failing fast (purpose=$purpose)",
                )
                throw AppException(noUrlError(purpose))
            }
            cache[trackId]?.let { cached ->
                if (!cached.isExpired(clock.nowMillis() + EXPIRY_GUARD_MS)) {
                    PlaybackTrace.log(PlaybackTrace.Stage.RESOLVE_CACHE_HIT, trackId, "itag=${cached.itag}")
                    return cached
                }
                cache.remove(trackId)
            }
        }

        if (host.playingThroughPage) {
            PlaybackTrace.warn(
                PlaybackTrace.Stage.RESOLVE_FAILED,
                trackId,
                "page is busy playing, not borrowing it (purpose=$purpose)",
            )
            throw AppException(noUrlError(purpose))
        }
        host.ensureStarted(trackId)
        val response = try {
            withTimeout(RESOLVE_TIMEOUT_MS) {
                // onSubscription runs once the collector is registered on the shared flow, so the
                // response can never be emitted into the gap between sending and listening.
                host.events
                    .onSubscription { requestPlayerResponse(trackId) }
                    .filterIsInstance<BridgeEvent.PlayerResponse>()
                    .first { it.videoId == trackId }
                    .payload
            }
        } catch (timeout: TimeoutCancellationException) {
            HakaiLog.warn(LogArea.RESOLVE, "player response timed out", timeout)
            PlaybackTrace.warn(
                PlaybackTrace.Stage.RESOLVE_FAILED,
                trackId,
                "no PLAYER_RESPONSE within ${RESOLVE_TIMEOUT_MS}ms",
            )
            throw AppException(AppError.ResolverBroken)
        }

        PlaybackTrace.log(
            PlaybackTrace.Stage.PLAYER_RESPONSE,
            trackId,
            "keys=${response.keys} streamingData=${response.containsKey("streamingData")}",
        )

        PlayerResponseParser.playabilityError(response)?.let { error ->
            PlaybackTrace.warn(PlaybackTrace.Stage.PLAYABILITY, trackId, "error=$error")
            throw AppException(error)
        }

        TrackLoudness.record(trackId, PlayerResponseParser.loudnessDb(response))

        val preferHighQuality = preferences.settings.firstOrNull()?.preferHighQualityAudio ?: true
        val available = PlayerResponseParser.formats(response)
        PlaybackTrace.log(
            PlaybackTrace.Stage.FORMATS,
            trackId,
            "withUrl=${available.size} audioOnly=${available.count { it.audioOnly }} " +
                "itags=${available.map { it.itag }}",
        )
        val format = PlayerResponseParser.pickAudioFormat(available, preferHighQuality)
        if (format == null) {
            lock.withLock {
                if (withoutDirectUrl.size >= CACHE_ENTRIES) withoutDirectUrl.remove(withoutDirectUrl.first())
                withoutDirectUrl += trackId
            }
            throw AppException(noUrlError(purpose))
        }

        val resolved = ResolvedStream(
            url = format.url,
            mimeType = format.mimeType.substringBefore(';').ifBlank { "audio/mp4" },
            itag = format.itag,
            contentLength = format.contentLength,
            bitrate = format.bitrate,
            expiresAtMillis = expiryFromUrl(format.url),
            requiresProxyHeaders = emptyMap(),
        )

        PlaybackTrace.log(
            PlaybackTrace.Stage.FORMAT_SELECTED,
            trackId,
            "itag=${format.itag} mime=${format.mimeType} bitrate=${format.bitrate} " +
                "audioOnly=${format.audioOnly} contentLength=${format.contentLength}",
        )
        PlaybackTrace.log(
            PlaybackTrace.Stage.STREAM_READY,
            trackId,
            "url=${PlaybackTrace.safeUrl(resolved.url)} expiresAt=${resolved.expiresAtMillis}",
        )

        lock.withLock {
            if (cache.size >= CACHE_ENTRIES) cache.remove(cache.keys.first())
            cache[trackId] = resolved
        }
        HakaiLog.debug(LogArea.RESOLVE) { "resolved itag=${resolved.itag} for a track" }
        return resolved
    }

    /**
     * A cipher-only response means different things to the two pipelines: playback still has the
     * WebView engine to fall back to, a download has nothing. Reporting the caller's own failure
     * is what stops the downloads list from explaining itself with a playback error.
     */
    private fun noUrlError(purpose: ResolvePurpose): AppError =
        if (purpose == ResolvePurpose.DOWNLOAD) AppError.DownloadUnavailable else AppError.PlaybackUnavailable

    /**
     * Drives the embedded player to the requested video and registers interest in its response.
     *
     * Asking alone is not enough: an embed page that has never been told to load anything sits in
     * the UNSTARTED state, where `getPlayerResponse()` returns null forever. The reference app has
     * the same split — its opcode 13 only registers interest, and the response is produced by the
     * page after an actual Load (see `docs/reference/playback.md`).
     *
     * The player is muted and left paused because this call only wants metadata; the audio itself
     * is ExoPlayer's job, and an unmuted page here would play the track twice.
     */
    private suspend fun requestPlayerResponse(trackId: String) {
        val sessionId = host.currentSessionId
        host.send(
            BridgeCommand.Batch(
                sessionId = sessionId,
                actions = listOf(
                    BridgeCommand.SetVolume(sessionId, 0f),
                    BridgeCommand.Load(
                        sessionId = sessionId,
                        videoId = trackId,
                        startSeconds = 0.0,
                        playWhenReady = false,
                    ),
                    BridgeCommand.RequestPlayerResponse(sessionId, trackId),
                ),
            ),
        )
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
