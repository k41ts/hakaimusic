package com.hakai.music.playback.bridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Native to JavaScript. Every command carries the session id it was issued for; the page rejects
 * anything that does not match, so a WebView that outlived its session cannot act on stale orders.
 */
@Serializable
sealed interface BridgeCommand {
    val sessionId: String

    @Serializable
    @SerialName("BATCH")
    data class Batch(
        override val sessionId: String,
        val actions: List<BridgeCommand>,
    ) : BridgeCommand

    @Serializable
    @SerialName("LOAD")
    data class Load(
        override val sessionId: String,
        val videoId: String,
        val startSeconds: Double = 0.0,
        val playWhenReady: Boolean = true,
    ) : BridgeCommand

    @Serializable
    @SerialName("PRELOAD")
    data class Preload(
        override val sessionId: String,
        val videoId: String,
    ) : BridgeCommand

    @Serializable
    @SerialName("REQUEST_PLAYER_RESPONSE")
    data class RequestPlayerResponse(
        override val sessionId: String,
        val videoId: String,
    ) : BridgeCommand

    @Serializable
    @SerialName("SET_PLAY_WHEN_READY")
    data class SetPlayWhenReady(
        override val sessionId: String,
        val playWhenReady: Boolean,
    ) : BridgeCommand

    @Serializable
    @SerialName("SEEK_TO")
    data class SeekTo(
        override val sessionId: String,
        val positionSeconds: Double,
    ) : BridgeCommand

    @Serializable
    @SerialName("SET_SPEED")
    data class SetSpeed(
        override val sessionId: String,
        val speed: Float,
    ) : BridgeCommand

    @Serializable
    @SerialName("SET_VOLUME")
    data class SetVolume(
        override val sessionId: String,
        val volume: Float,
    ) : BridgeCommand

    @Serializable
    @SerialName("STOP")
    data class Stop(
        override val sessionId: String,
    ) : BridgeCommand
}

/** JavaScript to native. Parsed defensively: a malformed payload is dropped, never trusted. */
sealed interface BridgeEvent {
    data class Connected(val href: String) : BridgeEvent
    data class StateChanged(val state: BridgeState, val playing: Boolean, val videoId: String?) : BridgeEvent
    data class Progress(
        val videoId: String?,
        val positionMs: Long,
        val durationMs: Long,
        val bufferedFraction: Float,
        /** Whether the page's player is actually in its playing state, not just ready. */
        val playing: Boolean = false,
        val muted: Boolean = false,
    ) : BridgeEvent

    data class PlayerResponse(val videoId: String, val payload: JsonObject) : BridgeEvent
    data class Failed(val where: String, val detail: String) : BridgeEvent
}

enum class BridgeState {
    IDLE,
    BUFFERING,
    READY,
    ENDED,
}

@Serializable
internal data class RawConnected(val href: String = "")

@Serializable
internal data class RawStateChanged(
    val state: String = "IDLE",
    val playing: Boolean = false,
    val videoId: String? = null,
)

@Serializable
internal data class RawProgress(
    val videoId: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedFraction: Float = 0f,
    val playing: Boolean = false,
    val muted: Boolean = false,
)

@Serializable
internal data class RawFailed(val where: String = "", val detail: String = "")

@Serializable
internal data class RawPlayerResponse(
    val videoId: String = "",
    val playabilityStatus: JsonElement? = null,
    val videoDetails: JsonElement? = null,
    val streamingData: JsonElement? = null,
    val playerConfig: JsonElement? = null,
)
