package com.hakai.music.source.youtube

import com.hakai.music.core.config.UserPreferences
import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.logging.PlaybackTrace
import com.hakai.music.playback.loudness.TrackLoudness
import com.hakai.music.core.util.Clock
import com.hakai.music.source.api.ResolvePurpose
import com.hakai.music.source.api.ResolvedStream
import com.hakai.music.source.api.StreamResolver
import com.hakai.music.di.IoDispatcher
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Singleton
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Resolves a stream straight from an InnerTube player response, with no page and no player.
 *
 * This exists because the WEB player response is cipher-only (see `docs/reference/playback.md` §7):
 * it yields no URL, so downloads cannot write a file and ExoPlayer has nothing to open. The mobile
 * and headset clients return the same formats with plain `url` fields, which makes one HTTP call
 * enough for both pipelines and keeps a WebView off the critical path.
 *
 * More than one such client is tried, in order, because none of them is reliable on its own — see
 * [firstUsableFormat].
 */
@Singleton
class DirectStreamResolver @Inject constructor(
    private val innerTubeClient: InnerTubeClient,
    private val preferences: UserPreferences,
    private val clock: Clock,
    private val okHttpClient: OkHttpClient,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : StreamResolver {

    /**
     * Identities YouTube just refused, until when. They go to the back of the walk for a while, so
     * the next songs do not each wait on the same refusal; they are still tried after the rest.
     */
    private val restingUntil = ConcurrentHashMap<InnerTubeClient.StreamingClient, Long>()

    private val lock = Mutex()

    /** Per purpose, because a download picks its own format and must not change the one playing. */
    private val cache = LinkedHashMap<Pair<String, ResolvePurpose>, ResolvedStream>()

    override suspend fun invalidate(trackId: String) {
        lock.withLock { cache.keys.removeAll { it.first == trackId } }
    }

    override suspend fun resolve(trackId: String, purpose: ResolvePurpose): ResolvedStream {
        require(trackId.length == VIDEO_ID_LENGTH) { "not a YouTube video id" }
        PlaybackTrace.log(PlaybackTrace.Stage.RESOLVE_REQUEST, trackId, "purpose=$purpose direct=true")

        val cacheKey = trackId to purpose
        lock.withLock {
            cache[cacheKey]?.let { cached ->
                if (!cached.isExpired(clock.nowMillis() + EXPIRY_GUARD_MS)) {
                    PlaybackTrace.log(PlaybackTrace.Stage.RESOLVE_CACHE_HIT, trackId, "itag=${cached.itag}")
                    return cached
                }
                cache.remove(cacheKey)
            }
        }

        val preferHighQuality = preferences.settings.firstOrNull()?.preferHighQualityAudio ?: true
        val (client, format) = firstUsableFormat(trackId, preferHighQuality, purpose)

        val resolved = ResolvedStream(
            url = format.url,
            mimeType = format.mimeType.substringBefore(';').ifBlank { "audio/mp4" },
            itag = format.itag,
            contentLength = format.contentLength,
            bitrate = format.bitrate,
            expiresAtMillis = expiryFromUrl(format.url),
            // The URL was minted for this identity and 403s for any other, so it travels with the
            // header that makes it openable.
            requiresProxyHeaders = mapOf("User-Agent" to client.userAgent),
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
            cache[cacheKey] = resolved
        }
        HakaiLog.debug(LogArea.RESOLVE) { "resolved itag=${resolved.itag} directly" }
        return resolved
    }

    /**
     * Asks each streaming identity in turn and keeps the first response that yields a real URL.
     *
     * No single client can be trusted any more: ANDROID_VR is regularly answered with "Sign in to
     * confirm you're not a bot" (which reaches us as a playability error and would otherwise sink
     * the whole resolve), while IOS returns the same track with plain urls. Walking the list is
     * what keeps a track on the ExoPlayer path — and downloadable at all, since a download has no
     * WebView engine to fall back to.
     *
     * The failure that surfaces is the last one seen, so the reported reason still describes a
     * genuine refusal rather than the walk itself. The winning client is returned alongside the
     * format because the URL is only openable as that client.
     */
    private suspend fun firstUsableFormat(
        trackId: String,
        preferHighQuality: Boolean,
        purpose: ResolvePurpose,
    ): Pair<InnerTubeClient.StreamingClient, StreamFormat> {
        var lastError: AppError? = null
        // Set while every identity so far failed on the wire rather than being answered. If that
        // holds to the end the network is the problem, not YouTube, and the caller needs to know
        // which, so the transport failure itself is what goes up.
        var transportFailure: IOException? = null
        var answered = false
        val now = clock.nowMillis()
        val (resting, ready) = InnerTubeClient.StreamingClient.entries.partition { (restingUntil[it] ?: 0L) > now }
        // A URL cut short is first blamed on the visitor id. About one fresh id in eight is bad from
        // birth and stays bad (2 of 15 measured 2026-12-20), so a single retry is not quite enough.
        var freshIdsLeft = FRESH_VISITOR_IDS
        val order = ArrayDeque(ready + resting)
        while (order.isNotEmpty()) {
            val client = order.removeFirst()
            val response = try {
                innerTubeClient.playerForStreaming(trackId, client)
            } catch (failure: AppException) {
                lastError = failure.error
                PlaybackTrace.warn(
                    PlaybackTrace.Stage.RESOLVE_FAILED,
                    trackId,
                    "client=$client transport refused (${failure.error})",
                )
                continue
            } catch (failure: IOException) {
                // No connection at all fails every identity the same way; asking the next one only
                // adds its own timeout to the wait.
                if (failure is UnknownHostException) throw failure
                transportFailure = failure
                PlaybackTrace.warn(PlaybackTrace.Stage.RESOLVE_FAILED, trackId, "client=$client I/O ${failure::class.simpleName}")
                continue
            }
            answered = true

            val playability = PlayerResponseParser.playabilityError(response)
            if (playability != null) {
                lastError = playability
                PlaybackTrace.warn(
                    PlaybackTrace.Stage.PLAYABILITY,
                    trackId,
                    "client=$client error=$playability",
                )
                continue
            }
            // A live stream has no finite progressive file to hand ExoPlayer or a download; the
            // WebView engine is the only thing that plays one. Logged and skipped rather than
            // thrown, so a misjudged verdict on one client cannot silently end the whole walk.
            if (PlayerResponseParser.isLive(response)) {
                lastError = AppError.PlaybackUnavailable
                PlaybackTrace.warn(PlaybackTrace.Stage.PLAYABILITY, trackId, "client=$client live stream")
                continue
            }

            val available = PlayerResponseParser.formats(response)
            PlaybackTrace.log(
                PlaybackTrace.Stage.FORMATS,
                trackId,
                "client=$client withUrl=${available.size} " +
                    "audioOnly=${available.count { it.audioOnly }} itags=${available.map { it.itag }}",
            )
            val picked = if (purpose == ResolvePurpose.DOWNLOAD) {
                PlayerResponseParser.pickDownloadFormat(available, preferHighQuality)
            } else {
                PlayerResponseParser.pickAudioFormat(available, preferHighQuality)
            }
            if (picked != null) {
                // A URL can be handed out and still refused when it is opened, or served only for
                // its opening megabyte. Its last byte, asked for here, finds both out before the
                // player does, while another identity can still be tried.
                if (!opens(picked.url, client, picked.contentLength)) {
                    // Only VISIONOS: the others are cut short whatever the id.
                    if (client == InnerTubeClient.StreamingClient.VISIONOS && freshIdsLeft > 0) {
                        freshIdsLeft--
                        innerTubeClient.resetClientConfig()
                        order.addFirst(client)
                        PlaybackTrace.warn(PlaybackTrace.Stage.RESOLVE_FAILED, trackId, "client=$client url cut short, fresh visitor id")
                        continue
                    }
                    restingUntil[client] = clock.nowMillis() + REST_MS
                    lastError = noFormatError(purpose)
                    PlaybackTrace.warn(PlaybackTrace.Stage.RESOLVE_FAILED, trackId, "client=$client url refused")
                    continue
                }
                restingUntil.remove(client)
                TrackLoudness.record(trackId, PlayerResponseParser.loudnessDb(response))
                return client to picked
            }
            lastError = noFormatError(purpose)
        }
        if (!answered) transportFailure?.let { throw it }
        throw AppException(lastError ?: noFormatError(purpose))
    }

    /**
     * Whether the URL serves its last byte as [client] (its first, when the length is unknown).
     * The last, because a URL without a usable visitor id or PO token serves its opening megabyte
     * and refuses the rest: a first-byte check passed it and the song stopped a minute in. Only a
     * refusal says no: a network hiccup here is not the URL's fault, and the player retries those
     * on its own.
     */
    private suspend fun opens(
        url: String,
        client: InnerTubeClient.StreamingClient,
        contentLength: Long?,
    ): Boolean = withContext(ioDispatcher) {
        val last = contentLength?.takeIf { it > 0 }?.minus(1) ?: 0L
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", client.userAgent)
            .header("Range", "bytes=$last-$last")
            .build()
        try {
            probeClient.newCall(request).execute().use { response -> response.code !in REFUSED }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            true
        }
    }

    private val probeClient by lazy {
        okHttpClient.newBuilder().cache(null).callTimeout(PROBE_TIMEOUT_S, TimeUnit.SECONDS).build()
    }

    private fun noFormatError(purpose: ResolvePurpose): AppError =
        if (purpose == ResolvePurpose.DOWNLOAD) AppError.DownloadUnavailable else AppError.PlaybackUnavailable

    /** Stream URLs carry their own `expire` in seconds; reading it drops a URL before it 403s. */
    private fun expiryFromUrl(url: String): Long? =
        Regex("[?&]expire=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000L)

    private companion object {
        const val VIDEO_ID_LENGTH = 11
        const val EXPIRY_GUARD_MS = 60_000L
        const val CACHE_ENTRIES = 32
        const val FRESH_VISITOR_IDS = 2
        const val REST_MS = 20L * 60 * 1000
        const val PROBE_TIMEOUT_S = 6L
        val REFUSED = setOf(401, 403, 410, 429)
    }
}
