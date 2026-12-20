package com.hakai.music.presentation.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.NotInterested
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
import com.hakai.music.domain.model.RecommendationSection
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.LocalIsTv
import com.hakai.music.presentation.theme.tvSheetHandle

/**
 * Wraps a screen's track lists with the one action sheet they share.
 *
 * [content] receives the callback to hand to every [TrackRow] overflow button. The track travels
 * through that call, so the sheet always acts on the row that opened it — there is no ambient
 * "current selection" for a later event to overwrite.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackActionsHost(
    modifier: Modifier = Modifier,
    viewModel: TrackActionsViewModel = hiltViewModel(),
    content: @Composable (onTrackMenu: (Track, RecommendationSection?) -> Unit) -> Unit,
) {
    val selected by viewModel.selected.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val rejection by viewModel.lastRejection.collectAsStateWithLifecycle()
    val pickingFor by viewModel.pickingPlaylistFor.collectAsStateWithLifecycle()
    val playlists by viewModel.localPlaylists.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    Box(modifier = modifier.fillMaxSize()) {
        content(viewModel::select)

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                // Clears the floating strip and navigation pill, which are drawn by the shell on
                // top of every screen.
                .padding(bottom = HakaiTheme.chromeInset),
        ) { data ->
            Snackbar(
                // Stage's navigation colour is black; the snackbar needs to stand off the page.
                containerColor = if (HakaiTheme.decor.stage) HakaiTheme.colors.control else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                // Only a rejection can be undone; a confirmation is just a line.
                action = data.visuals.actionLabel?.let { label ->
                    {
                        TextButton(onClick = viewModel::undoRejection) {
                            Text(text = label, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                },
            ) {
                Text(data.visuals.message)
            }
        }
    }

    // The strip is driven by the rejection, not raised at the call site: an action can be taken from
    // any list on the screen and the confirmation still belongs to this host.
    val removedMessage = stringResource(R.string.recommendation_removed)
    val undoLabel = stringResource(R.string.action_undo)
    LaunchedEffect(rejection?.feedback?.id) {
        if (rejection == null) return@LaunchedEffect
        snackbarHostState.showSnackbar(message = removedMessage, actionLabel = undoLabel, withDismissAction = false)
        viewModel.dismissRejectionNotice()
    }
    LaunchedEffect(notice) {
        val message = notice ?: return@LaunchedEffect
        // Cleared after showing: clearing first changes this effect's key and cancels the snackbar.
        snackbarHostState.showSnackbar(message = message, withDismissAction = false)
        viewModel.noticeShown()
    }

    if (pickingFor != null) {
        AddToPlaylistSheet(
            playlists = playlists,
            onDismiss = viewModel::closePlaylistPicker,
            onSelect = viewModel::addToPlaylist,
            onCreate = viewModel::addToNewPlaylist,
        )
    }

    val selection = selected
    if (selection != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = LocalIsTv.current)
        ModalBottomSheet(
            onDismissRequest = viewModel::dismiss,
            sheetState = sheetState,
            dragHandle = tvSheetHandle(),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            TrackActionSheetContent(
                track = selection.track,
                state = state,
                // Offered only where something actually recommended the track.
                canRejectRecommendation = selection.section != null,
                onPlayNext = viewModel::playNext,
                onAddToQueue = viewModel::addToQueue,
                onAddToPlaylist = viewModel::pickPlaylist,
                onToggleFavorite = viewModel::toggleFavorite,
                onDownload = rememberDownloadAction(viewModel::download),
                onNotInterested = viewModel::notInterested,
            )
        }
    }
}

@Composable
private fun TrackActionSheetContent(
    track: Track,
    state: TrackActionsState?,
    canRejectRecommendation: Boolean,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDownload: () -> Unit,
    onNotInterested: () -> Unit,
) {
    // Until the favourite and download lookups land, the sheet still names the right track and
    // still offers the two actions that need no lookup at all.
    val resolved = state?.takeIf { it.track.id == track.id }
    val isFavorite = resolved?.isFavorite == true
    val download = resolved?.download ?: DownloadAction.DOWNLOAD
    val names = rememberTrackNames(track)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = HakaiTheme.spacing.lg),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = HakaiTheme.spacing.lg, vertical = HakaiTheme.spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
        ) {
            Artwork(
                url = track.thumbnailUrl,
                fallbackText = track.title,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.size(48.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = names.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = names.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        SheetAction(
            icon = Icons.AutoMirrored.Filled.PlaylistPlay,
            label = stringResource(R.string.action_play_next),
            onClick = onPlayNext,
        )
        SheetAction(
            icon = Icons.AutoMirrored.Filled.QueueMusic,
            label = stringResource(R.string.action_add_to_queue),
            onClick = onAddToQueue,
        )
        SheetAction(
            icon = Icons.AutoMirrored.Filled.PlaylistAdd,
            label = stringResource(R.string.playlist_add_title),
            onClick = onAddToPlaylist,
        )
        SheetAction(
            icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            label = stringResource(
                if (isFavorite) R.string.action_remove_favorite else R.string.action_add_favorite,
            ),
            enabled = resolved != null,
            onClick = onToggleFavorite,
        )
        SheetAction(
            icon = download.icon(),
            label = stringResource(download.labelRes()),
            enabled = resolved != null && download.isActionable(),
            onClick = onDownload,
        )
        if (canRejectRecommendation) {
            SheetAction(
                icon = Icons.Filled.NotInterested,
                label = stringResource(R.string.action_not_interested),
                onClick = onNotInterested,
            )
        }
    }
}

@Composable
private fun SheetAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val tint = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = HakaiTheme.spacing.minTouchTarget)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = HakaiTheme.spacing.lg, vertical = HakaiTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.lg),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint)
        Text(text = label, style = MaterialTheme.typography.bodyLarge, color = tint)
    }
}

/** Only these two states have anything left to do; the rest are read-outs. */
private fun DownloadAction.isActionable(): Boolean =
    this == DownloadAction.DOWNLOAD || this == DownloadAction.FAILED

private fun DownloadAction.icon(): ImageVector = when (this) {
    DownloadAction.DOWNLOAD -> Icons.Filled.Download
    DownloadAction.IN_PROGRESS -> Icons.Filled.Downloading
    DownloadAction.DOWNLOADED -> Icons.Filled.Check
    DownloadAction.FAILED, DownloadAction.UNAVAILABLE -> Icons.Filled.ErrorOutline
}

private fun DownloadAction.labelRes(): Int = when (this) {
    DownloadAction.DOWNLOAD -> R.string.action_download
    DownloadAction.IN_PROGRESS -> R.string.action_downloading
    DownloadAction.DOWNLOADED -> R.string.action_downloaded
    DownloadAction.FAILED -> R.string.action_download_retry
    DownloadAction.UNAVAILABLE -> R.string.action_download_unavailable
}
