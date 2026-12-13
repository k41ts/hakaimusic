package com.hakai.music.source.youtube

import com.hakai.music.core.error.AppError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerResponseParserTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun parse(raw: String): JsonObject = json.parseToJsonElement(raw) as JsonObject

    @Test
    fun `an OK status is not an error`() {
        assertNull(PlayerResponseParser.playabilityError(parse("""{"playabilityStatus":{"status":"OK"}}""")))
    }

    @Test
    fun `a region block maps to geo restricted`() {
        val response = parse(
            """{"playabilityStatus":{"status":"UNPLAYABLE",
               "reason":"The uploader has not made this video available in your country"}}""",
        )
        assertEquals(AppError.GeoRestricted, PlayerResponseParser.playabilityError(response))
    }

    @Test
    fun `a bot check is not reported as an age restriction`() {
        val response = parse(
            """{"playabilityStatus":{"status":"LOGIN_REQUIRED",
               "reason":"Sign in to confirm you're not a bot"}}""",
        )
        assertEquals(AppError.PlaybackUnavailable, PlayerResponseParser.playabilityError(response))
    }

    @Test
    fun `a sign in prompt about age maps to age restricted`() {
        val response = parse(
            """{"playabilityStatus":{"status":"LOGIN_REQUIRED",
               "reason":"Sign in to confirm your age"}}""",
        )
        assertEquals(AppError.AgeRestricted, PlayerResponseParser.playabilityError(response))
    }

    @Test
    fun `a plain login requirement is not treated as age restriction`() {
        val response = parse("""{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Private video"}}""")
        assertEquals(AppError.PlaybackUnavailable, PlayerResponseParser.playabilityError(response))
    }

    @Test
    fun `an error status maps to not found`() {
        val response = parse("""{"playabilityStatus":{"status":"ERROR","reason":"Video unavailable"}}""")
        assertEquals(AppError.NotFound, PlayerResponseParser.playabilityError(response))
    }

    @Test
    fun `formats without a direct url are skipped`() {
        val response = parse(
            """{"streamingData":{"adaptiveFormats":[
                 {"itag":251,"mimeType":"audio/webm; codecs=\"opus\"","signatureCipher":"s=abc"},
                 {"itag":140,"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","url":"https://x/140","bitrate":128000,"contentLength":"4194304"}
               ]}}""",
        )
        val formats = PlayerResponseParser.formats(response)
        assertEquals(1, formats.size)
        assertEquals(140, formats.single().itag)
        assertEquals(4_194_304L, formats.single().contentLength)
        assertTrue(formats.single().audioOnly)
    }

    @Test
    fun `high quality preference picks the highest audio bitrate`() {
        val response = parse(
            """{"streamingData":{"adaptiveFormats":[
                 {"itag":139,"mimeType":"audio/mp4","url":"https://x/139","bitrate":48000},
                 {"itag":140,"mimeType":"audio/mp4","url":"https://x/140","bitrate":128000},
                 {"itag":137,"mimeType":"video/mp4","url":"https://x/137","bitrate":4000000}
               ]}}""",
        )
        val formats = PlayerResponseParser.formats(response)
        assertEquals(140, PlayerResponseParser.pickAudioFormat(formats, preferHighQuality = true)?.itag)
        assertEquals(139, PlayerResponseParser.pickAudioFormat(formats, preferHighQuality = false)?.itag)
    }

    @Test
    fun `falls back to a progressive format when no audio only stream exists`() {
        val response = parse(
            """{"streamingData":{"formats":[
                 {"itag":18,"mimeType":"video/mp4","url":"https://x/18","bitrate":500000}
               ]}}""",
        )
        val formats = PlayerResponseParser.formats(response)
        assertEquals(18, PlayerResponseParser.pickAudioFormat(formats, preferHighQuality = true)?.itag)
    }

    @Test
    fun `an empty streaming data yields no format`() {
        val formats = PlayerResponseParser.formats(parse("{}"))
        assertTrue(formats.isEmpty())
        assertNull(PlayerResponseParser.pickAudioFormat(formats, preferHighQuality = true))
    }
    @Test
    fun `loudness comes from the audio config`() {
        val response = parse("""{"playerConfig":{"audioConfig":{"loudnessDb":7.5}}}""")
        assertEquals(7.5, PlayerResponseParser.loudnessDb(response)!!, 0.0001)
    }

    @Test
    fun `the perceptual measurement wins when both are present`() {
        val response = parse(
            """{"playerConfig":{"audioConfig":{"loudnessDb":7.5,"perceptualLoudnessDb":-2.25}}}""",
        )
        assertEquals(-2.25, PlayerResponseParser.loudnessDb(response)!!, 0.0001)
    }

    @Test
    fun `a response without an audio config has no loudness`() {
        assertNull(PlayerResponseParser.loudnessDb(parse("""{"videoDetails":{"videoId":"abc"}}""")))
        assertNull(PlayerResponseParser.loudnessDb(parse("""{"playerConfig":{}}""")))
    }

    @Test
    fun `a non-numeric loudness is discarded rather than guessed at`() {
        val response = parse("""{"playerConfig":{"audioConfig":{"loudnessDb":"quite loud"}}}""")
        assertNull(PlayerResponseParser.loudnessDb(response))
    }

}
