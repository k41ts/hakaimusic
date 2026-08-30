package com.hakai.music.domain.model

data class Download(
    val trackId: String,
    val title: String,
    val artist: String?,
    val thumbnailUrl: String?,
    val status: DownloadStatus,
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val fileUri: String?,
    val mimeType: String?,
    val failureReason: String?,
    val updatedAt: Long,
) {
    val progress: Float?
        get() = totalBytes?.takeIf { it > 0 }?.let { (downloadedBytes.toFloat() / it).coerceIn(0f, 1f) }
}

enum class DownloadStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED,
}
