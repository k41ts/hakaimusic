package com.hakai.music.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubReleasesTest {

    private fun release(
        tag: String = "v1.0.42",
        assets: String = """
            {"name": "hakaimusic-1.0.42-debug.apk", "size": 31000000,
             "digest": "sha256:ABCDEF0123", "browser_download_url": "https://example.test/debug.apk"},
            {"name": "hakaimusic-1.0.42-release.apk", "size": 4000000,
             "browser_download_url": "https://example.test/release.apk"}
        """,
        draft: Boolean = false,
    ) = """
        {"tag_name": "$tag", "draft": $draft, "prerelease": false,
         "body": "Next starts at once.\n", "assets": [$assets]}
    """

    @Test
    fun `reads the version from the tag and picks the file for this build type`() {
        val parsed = parseLatestRelease(release(), "debug")!!
        assertEquals(42, parsed.versionCode)
        assertEquals("1.0.42", parsed.versionName)
        assertEquals("https://example.test/debug.apk", parsed.apkUrl)
        assertEquals(31_000_000L, parsed.sizeBytes)
        assertEquals("abcdef0123", parsed.sha256)
        assertEquals("Next starts at once.", parsed.notes)

        val release = parseLatestRelease(release(), "release")!!
        assertEquals("https://example.test/release.apk", release.apkUrl)
        assertNull(release.sha256)
    }

    @Test
    fun `a release without a file for this build type is not an update`() {
        val onlyRelease = release(
            assets = """{"name": "hakaimusic-1.0.42-release.apk", "browser_download_url": "https://example.test/r.apk"}""",
        )
        assertNull(parseLatestRelease(onlyRelease, "debug"))
    }

    @Test
    fun `drafts, odd tags and broken answers are ignored`() {
        assertNull(parseLatestRelease(release(draft = true), "debug"))
        assertNull(parseLatestRelease(release(tag = "nightly"), "debug"))
        assertNull(parseLatestRelease("not json", "debug"))
        assertNull(parseLatestRelease("""{"message": "Not Found"}""", "debug"))
    }
}
