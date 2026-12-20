package com.hakai.music.download

import com.hakai.music.download.storage.DownloadStorage.Companion.displayName
import com.hakai.music.source.youtube.PlayerResponseParser
import com.hakai.music.source.youtube.StreamFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadFileTest {

    private fun format(itag: Int, mime: String, bitrate: Int) = StreamFormat(
        itag = itag,
        url = "https://x/$itag",
        mimeType = mime,
        bitrate = bitrate,
        contentLength = 1L,
        audioOnly = mime.startsWith("audio/"),
    )

    @Test
    fun `file names keep other scripts and drop what file systems refuse`() {
        assertEquals("YOASOBI - 夜に駆ける", displayName("夜に駆ける", "YOASOBI", "id"))
        assertEquals("AC DC - Back in Black live", displayName("Back in Black: live?", "AC/DC", "id"))
        // The artist is not said twice when the title already names them.
        assertEquals("Adele - Hello", displayName("Adele - Hello", "Adele", "id"))
        assertEquals("Luis Fonsi - Despacito", displayName("Luis Fonsi - Despacito", "LuisFonsiVEVO", "id"))
        assertEquals("id", displayName("???", null, "id"))
    }

    @Test
    fun `a download is AAC even when Opus has the higher bitrate`() {
        val opus = format(251, "audio/webm; codecs=\"opus\"", 140_000)
        val aac = format(140, "audio/mp4; codecs=\"mp4a.40.2\"", 130_000)

        assertEquals(140, PlayerResponseParser.pickDownloadFormat(listOf(opus, aac), true)?.itag)
        assertEquals(251, PlayerResponseParser.pickAudioFormat(listOf(opus, aac), true)?.itag)
        assertEquals(251, PlayerResponseParser.pickDownloadFormat(listOf(opus), true)?.itag)
    }
}
