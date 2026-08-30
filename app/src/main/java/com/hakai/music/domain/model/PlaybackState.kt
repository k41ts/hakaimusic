package com.hakai.music.domain.model

import com.hakai.music.core.error.AppError

data class PlaybackState(
    val track: Track?,
    val isPlaying: Boolean,
    val status: PlaybackStatus,
    val positionMs: Long,
    val durationMs: Long,
    val bufferedPositionMs: Long,
    val speed: Float,
    val repeatMode: RepeatMode,
    val shuffleEnabled: Boolean,
    val engine: PlaybackEngineId,
    val error: AppError?,
) {
    companion object {
        val IDLE = PlaybackState(
            track = null,
            isPlaying = false,
            status = PlaybackStatus.IDLE,
            positionMs = 0L,
            durationMs = 0L,
            bufferedPositionMs = 0L,
            speed = 1f,
            repeatMode = RepeatMode.OFF,
            shuffleEnabled = false,
            engine = PlaybackEngineId.EXOPLAYER,
            error = null,
        )
    }
}

enum class PlaybackStatus {
    IDLE,
    BUFFERING,
    READY,
    ENDED,
    FAILED,
}

enum class PlaybackEngineId {
    EXOPLAYER,
    WEBVIEW,
}
