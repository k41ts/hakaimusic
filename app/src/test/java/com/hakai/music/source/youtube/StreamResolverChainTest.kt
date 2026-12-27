package com.hakai.music.source.youtube

import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.domain.model.Download
import com.hakai.music.domain.model.DownloadStatus
import com.hakai.music.domain.model.Track
import com.hakai.music.source.api.MediaSource
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.SearchPage
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.Channel
import com.hakai.music.core.util.Clock
import com.hakai.music.domain.repository.DownloadRepository
import com.hakai.music.source.api.ResolvePurpose
import com.hakai.music.source.api.ResolvedStream
import com.hakai.music.source.api.StreamResolver
import androidx.test.core.app.ApplicationProvider
import com.hakai.music.download.storage.DownloadStorage
import java.io.File
import java.io.IOException
import javax.inject.Provider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Robolectric, because every fallback path this exercises writes a PlaybackTrace line. */
@RunWith(RobolectricTestRunner::class)
class StreamResolverChainTest {

    private class FakeResolver(
        private val result: ResolvedStream? = null,
        private val failure: Throwable? = null,
    ) : StreamResolver {
        var calls = 0
            private set

        override suspend fun resolve(trackId: String, purpose: ResolvePurpose): ResolvedStream {
            calls++
            failure?.let { throw it }
            return requireNotNull(result)
        }

        override suspend fun invalidate(trackId: String) {
            invalidated += trackId
        }

        val invalidated = mutableListOf<String>()
    }

    private fun stream(url: String) = ResolvedStream(
        url = url,
        mimeType = "audio/mp4",
        itag = 140,
        contentLength = 1L,
        bitrate = 1,
        expiresAtMillis = null,
        requiresProxyHeaders = emptyMap(),
    )

    // --- FallbackStreamResolver -------------------------------------------------------------

    @Test
    fun `the page resolver is never asked when the direct one succeeds`() = runTest {
        val direct = FakeResolver(stream("https://direct"))
        val page = FakeResolver(stream("https://page"))

        val resolved = FallbackStreamResolver(direct, page, uploads(), backgroundScope).resolve(ID, ResolvePurpose.PLAYBACK)

        assertEquals("https://direct", resolved.url)
        assertEquals(0, page.calls)
    }

    @Test
    fun `an app failure in the direct resolver falls through to the page`() = runTest {
        val direct = FakeResolver(failure = AppException(AppError.PlaybackUnavailable))
        val page = FakeResolver(stream("https://page"))

        val resolved = FallbackStreamResolver(direct, page, uploads(), backgroundScope).resolve(ID, ResolvePurpose.PLAYBACK)

        assertEquals("https://page", resolved.url)
        assertEquals(1, page.calls)
    }

    @Test
    fun `a repeated transport failure goes up as the network failure it is`() = runTest {
        val direct = FakeResolver(failure = IOException("offline"))
        val page = FakeResolver(stream("https://page"))

        val thrown = runCatching {
            FallbackStreamResolver(direct, page, uploads(), backgroundScope).resolve(ID, ResolvePurpose.PLAYBACK)
        }.exceptionOrNull()

        // The page rides the same connection; trying it would only add its own wait.
        assertTrue(thrown is IOException)
        assertEquals(0, page.calls)
    }

    @Test
    fun `a page failure is what the caller sees when both fail`() = runTest {
        val direct = FakeResolver(failure = AppException(AppError.PlaybackUnavailable))
        val page = FakeResolver(failure = AppException(AppError.ResolverBroken))

        val thrown = runCatching {
            FallbackStreamResolver(direct, page, uploads(), backgroundScope).resolve(ID, ResolvePurpose.PLAYBACK)
        }.exceptionOrNull()

        assertEquals(AppError.ResolverBroken, (thrown as AppException).error)
    }

    private class FakeSource(private val results: List<Track>) : MediaSource {
        var searches = 0
            private set

        override suspend fun search(query: String, continuation: String?, filter: SearchFilter): SearchPage {
            searches++
            return SearchPage(results.map(SearchResult::TrackResult), continuation = null)
        }

        override suspend fun suggestions(query: String): List<String> = emptyList()
        override suspend fun getTrack(id: String): Track? = null
        override suspend fun getPlaylist(id: String, continuation: String?): Playlist? = null
        override suspend fun getChannel(id: String, continuation: String?): Channel? = null
        override suspend fun getRelated(id: String, continuation: String?): SearchPage = SearchPage(emptyList(), null)
    }

    private object StillClock : Clock {
        override fun nowMillis(): Long = 0L
        override fun elapsedRealtimeMillis(): Long = 0L
    }

    private fun uploads(source: MediaSource = FakeSource(emptyList())) = OtherUploads(source, StillClock)

    private fun song(id: String, title: String = "TULUS - Teh Hijau", seconds: Int = 200) = Track(
        id = id,
        title = title,
        artist = "Tulus",
        channelId = null,
        thumbnailUrl = null,
        durationMs = seconds * 1_000L,
        source = TrackSource.YOUTUBE,
        addedAt = null,
    )

    /** Refuses every id but the ones it is given. */
    private inner class PickyResolver(private vararg val plays: String) : StreamResolver {
        val asked = mutableListOf<String>()
        override suspend fun resolve(trackId: String, purpose: ResolvePurpose): ResolvedStream {
            asked += trackId
            if (trackId !in plays) throw AppException(AppError.PlaybackUnavailable)
            return stream("https://$trackId")
        }

        override suspend fun invalidate(trackId: String) = Unit
    }

    @Test
    fun `a refused song plays from another upload of it, and keeps doing so`() = runTest {
        val direct = PickyResolver("second")
        val page = FakeResolver(stream("https://page"))
        val source = FakeSource(listOf(song(ID), song("wrong", "TULUS - Monokrom"), song("first"), song("second")))
        val uploads = uploads(source).apply { remember(listOf(song(ID))) }
        val chain = FallbackStreamResolver(direct, page, uploads, backgroundScope)

        assertEquals("https://second", chain.resolve(ID, ResolvePurpose.PLAYBACK).url)
        assertEquals("https://second", chain.resolve(ID, ResolvePurpose.PLAYBACK).url)

        assertEquals(listOf(ID, "first", "second", ID, "second"), direct.asked)
        assertEquals(1, source.searches)
        assertEquals(0, page.calls)
    }

    @Test
    fun `without another upload that plays the page is asked as before`() = runTest {
        val page = FakeResolver(stream("https://page"))
        val uploads = uploads(FakeSource(listOf(song("first")))).apply { remember(listOf(song(ID))) }

        val resolved = FallbackStreamResolver(PickyResolver(), page, uploads, backgroundScope).resolve(ID, ResolvePurpose.PLAYBACK)

        assertEquals("https://page", resolved.url)
    }

    @Test
    fun `a download never takes another upload`() = runTest {
        val page = FakeResolver(stream("https://page"))
        val uploads = uploads(FakeSource(listOf(song("first")))).apply { remember(listOf(song(ID))) }

        val resolved = FallbackStreamResolver(PickyResolver("first"), page, uploads, backgroundScope).resolve(ID, ResolvePurpose.DOWNLOAD)

        assertEquals("https://page", resolved.url)
    }

    @Test
    fun `a song that broke off while playing goes to the other upload first`() = runTest {
        val direct = PickyResolver(ID, "first")
        val uploads = uploads(FakeSource(listOf(song("first")))).apply { remember(listOf(song(ID))) }
        val chain = FallbackStreamResolver(direct, FakeResolver(), uploads, backgroundScope)

        assertEquals("https://$ID", chain.resolve(ID, ResolvePurpose.PLAYBACK).url)
        uploads.distrust(ID)
        assertEquals("https://first", chain.resolve(ID, ResolvePurpose.PLAYBACK).url)
    }

    @Test
    fun `only the same recording counts as another upload`() {
        fun same(wanted: Track, other: Track) = OtherUploads.isSameRecording(wanted, other)
        val studio = song("a", "Taylor Swift - Love Story (Official Music Video)", 236)

        assertTrue(same(studio, song("b", "Love Story - Taylor Swift (Lyrics)", 235)))
        assertFalse(same(studio, song("b", "Taylor Swift - Love Story (Taylor's Version)", 236)))
        assertFalse(same(studio, song("b", "Taylor Swift - Love Story (Live)", 236)))
        assertFalse(same(studio, song("b", "Taylor Swift - Love Story", 260)))
        assertFalse(same(studio, song("b", "Taylor Swift - Style", 236)))
        assertTrue(
            same(
                song("a", "right now - one direction | speed up [ tiktok version ]", 166),
                song("b", "right now // one direction (sped up)", 166),
            ),
        )
    }

    // --- OfflineFirstStreamResolver ---------------------------------------------------------

    private class FakeDownloads(private val download: Download?) : DownloadRepository {
        override fun observeDownloads(): Flow<List<Download>> = flowOf(listOfNotNull(download))
        override fun observeDownload(trackId: String): Flow<Download?> = flowOf(download)
        override suspend fun enqueue(track: Track) = Unit
        override suspend fun pause(trackId: String) = Unit
        override suspend fun resume(trackId: String) = Unit
        override suspend fun cancel(trackId: String) = Unit
        override suspend fun retry(trackId: String) = Unit
        override suspend fun delete(trackId: String) = Unit
        override suspend fun recoverInterrupted() = Unit
    }

    private fun download(status: DownloadStatus, fileUri: String?) = Download(
        trackId = ID,
        title = "t",
        artist = null,
        thumbnailUrl = null,
        status = status,
        downloadedBytes = 1L,
        totalBytes = 1L,
        fileUri = fileUri,
        mimeType = "audio/mp4",
        failureReason = null,
        updatedAt = 0L,
    )

    private fun offlineFirst(download: Download?, network: StreamResolver) =
        OfflineFirstStreamResolver(
            Provider { FakeDownloads(download) },
            network,
            DownloadStorage(ApplicationProvider.getApplicationContext()),
        )

    @Test
    fun `a completed download plays from disk without touching the network`() = runTest {
        val network = FakeResolver(stream("https://network"))

        val saved = savedFile(byteArrayOf(1))

        val resolved = offlineFirst(download(DownloadStatus.COMPLETED, saved), network)
            .resolve(ID, ResolvePurpose.PLAYBACK)

        assertEquals(saved, resolved.url)
        assertEquals(0, network.calls)
        // A local file must never be evicted mid-playback for being stale.
        assertFalse(resolved.isExpired(Long.MAX_VALUE))
    }

    @Test
    fun `a saved song deleted in a file manager streams instead of failing`() = runTest {
        val network = FakeResolver(stream("https://network"))

        val resolved = offlineFirst(download(DownloadStatus.COMPLETED, "file:/music/gone.m4a"), network)
            .resolve(ID, ResolvePurpose.PLAYBACK)

        assertEquals("https://network", resolved.url)
    }

    @Test
    fun `a saved song that lost its contents streams instead of failing`() = runTest {
        val network = FakeResolver(stream("https://network"))

        val resolved = offlineFirst(download(DownloadStatus.COMPLETED, savedFile(byteArrayOf())), network)
            .resolve(ID, ResolvePurpose.PLAYBACK)

        assertEquals("https://network", resolved.url)
    }

    private fun savedFile(contents: ByteArray): String =
        File.createTempFile("saved", ".m4a").apply { deleteOnExit(); writeBytes(contents) }.toURI().toString()

    @Test
    fun `a refused url is forgotten by every resolver in the chain`() = runTest {
        val direct = FakeResolver(stream("https://direct"))
        val page = FakeResolver(stream("https://page"))

        offlineFirst(null, FallbackStreamResolver(direct, page, uploads(), backgroundScope)).invalidate(ID)

        assertEquals(listOf(ID), direct.invalidated)
        assertEquals(listOf(ID), page.invalidated)
    }

    @Test
    fun `an unfinished download still resolves over the network`() = runTest {
        val network = FakeResolver(stream("https://network"))

        val resolved = offlineFirst(download(DownloadStatus.RUNNING, null), network)
            .resolve(ID, ResolvePurpose.PLAYBACK)

        assertEquals("https://network", resolved.url)
    }

    @Test
    fun `a completed download with no file on record resolves over the network`() = runTest {
        val network = FakeResolver(stream("https://network"))

        val resolved = offlineFirst(download(DownloadStatus.COMPLETED, null), network)
            .resolve(ID, ResolvePurpose.PLAYBACK)

        assertEquals("https://network", resolved.url)
    }

    @Test
    fun `a download never resolves to the file it is trying to replace`() = runTest {
        val network = FakeResolver(stream("https://network"))

        val resolved = offlineFirst(download(DownloadStatus.COMPLETED, "file:/music/a.m4a"), network)
            .resolve(ID, ResolvePurpose.DOWNLOAD)

        assertEquals("https://network", resolved.url)
        assertTrue(network.calls == 1)
    }

    private companion object {
        const val ID = "dQw4w9WgXcQ"
    }
}
