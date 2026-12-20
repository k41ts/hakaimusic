package com.hakai.music.playback

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import androidx.test.core.app.ApplicationProvider
import com.hakai.music.playback.engines.GiveUpOnRejectedStreamPolicy
import com.hakai.music.playback.engines.ResolvingStreamDataSourceFactory
import com.hakai.music.playback.engines.StreamResolveException
import com.hakai.music.source.api.ResolvePurpose
import com.hakai.music.source.api.ResolvedStream
import com.hakai.music.source.api.StreamResolver
import java.io.IOException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A phone that changes networks mid-song: the URL it was reading is refused from then on. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
class StaleStreamUrlTest {

    private val server = MockWebServer()

    /** Caches like the real one, and hands out a new URL only once the old one is forgotten. */
    private inner class CachingResolver(private val itags: List<Int>) : StreamResolver {
        var minted = 0
        private var cached: ResolvedStream? = null

        override suspend fun resolve(trackId: String, purpose: ResolvePurpose): ResolvedStream =
            cached ?: ResolvedStream(
                url = server.url("/url$minted").toString(),
                mimeType = "audio/webm",
                itag = itags[minted++],
                contentLength = 100L,
                bitrate = null,
                expiresAtMillis = null,
                requiresProxyHeaders = emptyMap(),
            ).also { cached = it }

        override suspend fun invalidate(trackId: String) {
            cached = null
        }
    }

    @Before fun start() = server.start()

    @After fun stop() = server.close()

    private fun source(resolver: StreamResolver) = ResolvingStreamDataSourceFactory(
        ApplicationProvider.getApplicationContext(),
        OkHttpClient(),
        resolver,
    ).createDataSource()

    private fun at(position: Long) = DataSpec.Builder().setUri(trackUri("dQw4w9WgXcQ")).setPosition(position).build()

    private fun answer(code: Int) = server.enqueue(MockResponse.Builder().code(code).body("x").build())

    @Test
    fun `a refused url is replaced and the song continues from the same byte`() {
        val resolver = CachingResolver(listOf(251, 251))
        val source = source(resolver)
        answer(206)
        answer(403)
        answer(206)

        source.open(at(0))
        source.close()
        assertThrows(HttpDataSource.InvalidResponseCodeException::class.java) { source.open(at(60)) }
        source.close()
        source.open(at(60))

        assertEquals(2, resolver.minted)
        assertEquals("/url0", server.takeRequest().url.encodedPath)
        assertEquals("/url0", server.takeRequest().url.encodedPath)
        val resumed = server.takeRequest()
        assertEquals("/url1", resumed.url.encodedPath)
        assertEquals("bytes=60-", resumed.headers["Range"])
    }

    @Test
    fun `a new url for another encoding is not continued from the old offset`() {
        val source = source(CachingResolver(listOf(251, 140)))
        answer(206)
        answer(403)

        source.open(at(0))
        source.close()
        assertThrows(IOException::class.java) { source.open(at(60)) }
        source.close()
        assertThrows(StreamResolveException::class.java) { source.open(at(60)) }
    }

    @Test
    fun `refusals are retried twice and then given up`() {
        val policy = GiveUpOnRejectedStreamPolicy()
        val refused = HttpDataSource.InvalidResponseCodeException(403, "", null, emptyMap(), at(0), ByteArray(0))
        fun delay(errors: Int) = policy.getRetryDelayMsFor(
            LoadErrorInfo(LoadEventInfo(1L, at(0), 0L), MediaLoadData(C.DATA_TYPE_MEDIA), refused, errors),
        )

        assertEquals(250L, delay(1))
        assertEquals(250L, delay(2))
        assertEquals(C.TIME_UNSET, delay(3))
    }

    @Test
    fun `dropped connections before a refusal do not use up the new urls`() {
        val policy = GiveUpOnRejectedStreamPolicy()
        val refused = HttpDataSource.InvalidResponseCodeException(403, "", null, emptyMap(), at(0), ByteArray(0))

        fun delay(error: IOException, errors: Int) = policy.getRetryDelayMsFor(
            LoadErrorInfo(LoadEventInfo(1L, at(0), 0L), MediaLoadData(C.DATA_TYPE_MEDIA), error, errors),
        )

        (1..4).forEach { delay(IOException("dropped"), it) }
        assertEquals(250L, delay(refused, 5))
        assertEquals(250L, delay(refused, 6))
        assertEquals(C.TIME_UNSET, delay(refused, 7))
    }
}
