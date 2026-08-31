package com.hakai.music.data.mapper

import com.hakai.music.data.local.dao.HistoryRow
import com.hakai.music.data.local.dao.ListeningEventRow
import com.hakai.music.data.local.entity.DownloadEntity
import com.hakai.music.data.local.entity.TrackEntity
import com.hakai.music.domain.model.Download
import com.hakai.music.domain.model.DownloadStatus
import com.hakai.music.domain.model.HistoryEntry
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource

fun TrackEntity.toDomain(): Track = Track(
    id = id,
    title = title,
    artist = artist,
    channelId = channelId,
    thumbnailUrl = thumbnailUrl,
    durationMs = durationMs,
    source = source.toTrackSource(),
    addedAt = addedAt,
)

fun Track.toEntity(): TrackEntity = TrackEntity(
    id = id,
    title = title,
    artist = artist,
    channelId = channelId,
    thumbnailUrl = thumbnailUrl,
    durationMs = durationMs,
    source = source.name,
    addedAt = addedAt,
)

fun HistoryRow.toDomain(): HistoryEntry = HistoryEntry(
    track = Track(
        id = id,
        title = title,
        artist = artist,
        channelId = channelId,
        thumbnailUrl = thumbnailUrl,
        durationMs = durationMs,
        source = source.toTrackSource(),
        addedAt = addedAt,
    ),
    playedAt = playedAt,
    playCount = playCount,
)

fun ListeningEventRow.toTrack(): Track = Track(
    id = trackId,
    title = title,
    artist = artist,
    channelId = channelId,
    thumbnailUrl = thumbnailUrl,
    durationMs = durationMs,
    source = source.toTrackSource(),
    addedAt = addedAt,
)

fun DownloadEntity.toDomain(track: Track?): Download = Download(
    trackId = trackId,
    title = track?.title ?: trackId,
    artist = track?.artist,
    thumbnailUrl = track?.thumbnailUrl,
    status = status.toDownloadStatus(),
    downloadedBytes = downloadedBytes,
    totalBytes = totalBytes,
    fileUri = fileUri,
    mimeType = mimeType,
    failureReason = failureReason,
    updatedAt = updatedAt,
)

/**
 * Unknown persisted values fall back to [TrackSource.YOUTUBE] rather than throwing: a row written
 * by a newer build must not make the whole library unreadable on a downgrade.
 */
private fun String.toTrackSource(): TrackSource =
    TrackSource.entries.firstOrNull { it.name == this } ?: TrackSource.YOUTUBE

private fun String.toDownloadStatus(): DownloadStatus =
    DownloadStatus.entries.firstOrNull { it.name == this } ?: DownloadStatus.FAILED
