package com.hakai.music.core.config

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppConfigTest {

    private val validHash = "a".repeat(64)

    @Test
    fun `the baked default is valid`() {
        assertTrue(AppConfig.DEFAULT.isValid())
    }

    @Test
    fun `a script url without a hash is rejected`() {
        val config = AppConfig.DEFAULT.copy(
            bridgeScriptUrl = "https://example.com/bridge.js",
            bridgeScriptSha256 = null,
        )
        assertFalse(config.isValid())
    }

    @Test
    fun `a plain http script url is rejected`() {
        val config = AppConfig.DEFAULT.copy(
            bridgeScriptUrl = "http://example.com/bridge.js",
            bridgeScriptSha256 = validHash,
        )
        assertFalse(config.isValid())
    }

    @Test
    fun `a malformed hash is rejected`() {
        val config = AppConfig.DEFAULT.copy(
            bridgeScriptUrl = "https://example.com/bridge.js",
            bridgeScriptSha256 = "not-a-hash",
        )
        assertFalse(config.isValid())
    }

    @Test
    fun `a properly hashed https script is accepted`() {
        val config = AppConfig.DEFAULT.copy(
            bridgeScriptUrl = "https://example.com/bridge.js",
            bridgeScriptSha256 = validHash,
        )
        assertTrue(config.isValid())
    }

    @Test
    fun `an absurd timeout is rejected`() {
        assertFalse(AppConfig.DEFAULT.copy(requestTimeoutMs = 0L).isValid())
        assertFalse(AppConfig.DEFAULT.copy(requestTimeoutMs = 10_000_000L).isValid())
    }

    @Test
    fun `a negative version is rejected`() {
        assertFalse(AppConfig.DEFAULT.copy(version = 0).isValid())
    }

    @Test
    fun `nonsense itags are rejected`() {
        assertFalse(AppConfig.DEFAULT.copy(preferredItags = listOf(140, -1)).isValid())
    }
}
