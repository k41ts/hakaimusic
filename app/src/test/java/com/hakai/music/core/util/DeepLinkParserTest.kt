package com.hakai.music.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkParserTest {

    @Test
    fun `parses a standard watch url`() {
        val link = DeepLinkParser.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertEquals(DeepLink.Track("dQw4w9WgXcQ", null), link)
    }

    @Test
    fun `parses a short url with a timestamp`() {
        val link = DeepLinkParser.parse("https://youtu.be/dQw4w9WgXcQ?t=90")
        assertEquals(DeepLink.Track("dQw4w9WgXcQ", 90L), link)
    }

    @Test
    fun `parses an hms timestamp`() {
        val link = DeepLinkParser.parse("https://youtu.be/dQw4w9WgXcQ?t=1h2m3s")
        assertEquals(DeepLink.Track("dQw4w9WgXcQ", 3723L), link)
    }

    @Test
    fun `parses a music host url`() {
        val link = DeepLinkParser.parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ")
        assertEquals(DeepLink.Track("dQw4w9WgXcQ", null), link)
    }

    @Test
    fun `prefers the video id when a watch url also carries a list`() {
        val link = DeepLinkParser.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123456")
        assertEquals(DeepLink.Track("dQw4w9WgXcQ", null), link)
    }

    @Test
    fun `parses a playlist url`() {
        val link = DeepLinkParser.parse("https://www.youtube.com/playlist?list=PLabcdef123")
        assertEquals(DeepLink.Playlist("PLabcdef123"), link)
    }

    @Test
    fun `parses a shorts url`() {
        val link = DeepLinkParser.parse("https://www.youtube.com/shorts/dQw4w9WgXcQ")
        assertEquals(DeepLink.Track("dQw4w9WgXcQ", null), link)
    }

    @Test
    fun `parses a channel id url`() {
        val link = DeepLinkParser.parse("https://www.youtube.com/channel/UCuAXFkgsw1L7xaCfnd5JJOw")
        assertEquals(DeepLink.Channel("UCuAXFkgsw1L7xaCfnd5JJOw"), link)
    }

    @Test
    fun `parses a handle url`() {
        val link = DeepLinkParser.parse("https://www.youtube.com/@someartist")
        assertEquals(DeepLink.Channel("@someartist"), link)
    }

    @Test
    fun `parses a search url and decodes the query`() {
        val link = DeepLinkParser.parse("https://www.youtube.com/results?search_query=lo%20fi%20beats")
        assertEquals(DeepLink.Search("lo fi beats"), link)
    }

    @Test
    fun `parses the app scheme`() {
        val link = DeepLinkParser.parse("hakaimusic://track?id=dQw4w9WgXcQ&t=12")
        assertEquals(DeepLink.Track("dQw4w9WgXcQ", 12L), link)
    }

    @Test
    fun `rejects a foreign host`() {
        assertNull(DeepLinkParser.parse("https://evil.example.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun `rejects a host that merely ends with the allowed one`() {
        assertNull(DeepLinkParser.parse("https://notyoutube.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun `rejects a malformed video id`() {
        assertNull(DeepLinkParser.parse("https://www.youtube.com/watch?v=../../etc/passwd"))
    }

    @Test
    fun `rejects a video id of the wrong length`() {
        assertNull(DeepLinkParser.parse("https://www.youtube.com/watch?v=tooshort"))
    }

    @Test
    fun `rejects a javascript scheme`() {
        assertNull(DeepLinkParser.parse("javascript:alert(1)"))
    }

    @Test
    fun `rejects a file scheme`() {
        assertNull(DeepLinkParser.parse("file:///data/data/com.hakai.music/databases/hakai.db"))
    }

    @Test
    fun `rejects an unknown app path`() {
        assertNull(DeepLinkParser.parse("hakaimusic://exec?cmd=rm"))
    }
}
