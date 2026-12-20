package com.hakai.music.presentation.screens.downloads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
import com.hakai.music.domain.model.Download
import com.hakai.music.domain.model.DownloadStatus
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.EmptyState
import com.hakai.music.presentation.theme.HakaiTheme

@Composable
fun DownloadsScreen(
    contentPadding: PaddingValues,
    onPlay: (List<Track>, Int) -> Unit,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
        Text(
            // Stage sets page titles in sentence case, as the web app does.
            text = if (HakaiTheme.decor.stage) "Downloads" else "DOWNLOADS",
            style = if (HakaiTheme.decor.stage) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displayMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(HakaiTheme.spacing.lg),
        )

        if (downloads.isEmpty()) {
            EmptyState(stringResource(R.string.state_nothing_here))
            return@Column
        }

        val playable = downloads.filter { it.status == DownloadStatus.COMPLETED }.map { it.toTrack() }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm),
        ) {
            itemsIndexed(downloads, key = { _, download -> download.trackId }) { _, download ->
                DownloadRow(
                    download = download,
                    onPlay = {
                        val index = playable.indexOfFirst { it.id == download.trackId }
                        if (index >= 0) onPlay(playable, index)
                    },
                    onPause = { viewModel.pause(download.trackId) },
                    onResume = { viewModel.resume(download.trackId) },
                    onRetry = { viewModel.retry(download.trackId) },
                    onDelete = { viewModel.delete(download.trackId) },
                )
            }
        }
    }
}

@Composable
private fun DownloadRow(
    download: Download,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
        ) {
            Artwork(
                url = download.thumbnailUrl,
                fallbackText = download.title,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.size(52.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = download.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = download.statusLabel(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            when (download.status) {
                DownloadStatus.RUNNING, DownloadStatus.QUEUED -> ActionButton(
                    icon = Icons.Filled.Pause,
                    description = stringResource(R.string.cd_pause),
                    onClick = onPause,
                )

                DownloadStatus.PAUSED -> ActionButton(
                    icon = Icons.Filled.PlayArrow,
                    description = "Resume download",
                    onClick = onResume,
                )

                DownloadStatus.FAILED, DownloadStatus.CANCELLED -> ActionButton(
                    icon = Icons.Filled.Refresh,
                    description = stringResource(R.string.action_retry),
                    onClick = onRetry,
                )

                DownloadStatus.COMPLETED -> ActionButton(
                    icon = Icons.Filled.PlayArrow,
                    description = stringResource(R.string.cd_play),
                    onClick = onPlay,
                )
            }

            ActionButton(
                icon = Icons.Filled.Close,
                description = "Delete download",
                onClick = onDelete,
            )
        }

        val progress = download.progress
        if (download.status == DownloadStatus.RUNNING && progress != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .height(2.dp)
                        .background(MaterialTheme.colorScheme.onSurface),
                )
            }
        }
    }
}

@Composable
private fun ActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget)) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun Download.statusLabel(): String = when (status) {
    DownloadStatus.QUEUED -> "Queued"
    DownloadStatus.RUNNING -> progress?.let { "${(it * 100).toInt()}%" } ?: "Downloading"
    DownloadStatus.PAUSED -> "Paused"
    DownloadStatus.COMPLETED ->
        if (fileUri?.let { it.startsWith("content:") || it.contains("/Music/") } == true) "Saved in Music/HakaiMusic" else "Saved"
    DownloadStatus.CANCELLED -> "Cancelled"
    DownloadStatus.FAILED -> failureReason ?: "Failed"
}

private fun Download.toTrack(): Track = Track(
    id = trackId,
    title = title,
    artist = artist,
    channelId = null,
    thumbnailUrl = thumbnailUrl,
    durationMs = null,
    source = TrackSource.LOCAL,
    addedAt = updatedAt,
)
