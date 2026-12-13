package com.hakai.music.presentation.screens.player

import androidx.compose.foundation.background
import android.os.Build
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import coil3.compose.AsyncImage
import com.hakai.music.presentation.components.TrackRow
import com.hakai.music.presentation.components.squareCover
import com.hakai.music.presentation.theme.LocalPlayingAccent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Downloading
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
import com.hakai.music.core.util.formatDuration
import com.hakai.music.domain.model.PlaybackStatus
import com.hakai.music.domain.model.Download
import com.hakai.music.domain.model.DownloadStatus
import com.hakai.music.domain.model.PlaybackState
import com.hakai.music.domain.model.RepeatMode
import com.hakai.music.domain.model.Playlist
import com.hakai.music.presentation.PlaybackViewModel
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.rememberTrackNames
import com.hakai.music.presentation.components.EmptyState
import com.hakai.music.presentation.components.ScreenHeader
import com.hakai.music.presentation.components.WaveformSeekBar
import com.hakai.music.presentation.theme.HakaiTheme

@Composable
fun NowPlayingScreen(
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    viewModel: PlaybackViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isFavorite by viewModel.isCurrentTrackFavorite.collectAsStateWithLifecycle()
    val download by viewModel.currentTrackDownload.collectAsStateWithLifecycle()
    val playlists by viewModel.localPlaylists.collectAsStateWithLifecycle()
    var playlistSheetOpen by remember { mutableStateOf(false) }

    if (HakaiTheme.decor.stage) {
        StageNowPlaying(
            state = state,
            isFavorite = isFavorite,
            download = download,
            viewModel = viewModel,
            onBack = onBack,
            onOpenQueue = onOpenQueue,
            onAddToPlaylist = { playlistSheetOpen = true },
        )
    } else Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = HakaiTheme.spacing.screenPadding)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.lg),
    ) {
        ScreenHeader(
            title = "Now Playing",
            onBack = onBack,
            trailing = {
                IconButton(
                    onClick = viewModel::toggleFavorite,
                    enabled = state.track != null,
                    modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget),
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(
                            if (isFavorite) R.string.cd_unfavorite else R.string.cd_favorite,
                        ),
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
            },
        )

        val track = state.track
        if (track == null) {
            EmptyState(stringResource(R.string.state_nothing_here))
            return@Column
        }

        Artwork(
            url = track.thumbnailUrl,
            fallbackText = track.title,
            // Aurora shows the cover as a disc, as its reference does; Monochrome keeps the
            // rounded square it has always used.
            shape = if (HakaiTheme.decor.circularPlayerArtwork) CircleShape else MaterialTheme.shapes.extraLarge,
            contentDescription = stringResource(R.string.cd_artwork),
            modifier = Modifier
                .fillMaxWidth(ARTWORK_WIDTH_FRACTION)
                .aspectRatio(1f)
                .align(Alignment.CenterHorizontally),
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.xs),
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artist.orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        WaveformSeekBar(
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            seed = track.id,
            onSeek = viewModel::seekTo,
            contentDescription = stringResource(R.string.cd_seek_bar),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatDuration(state.positionMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = formatDuration(state.durationMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        TransportControls(
            state = state,
            onShuffle = viewModel::toggleShuffle,
            onPrevious = viewModel::previous,
            onTogglePlayPause = viewModel::togglePlayPause,
            onNext = viewModel::next,
            onRepeat = viewModel::cycleRepeatMode,
        )

        LyricsSection()

        SecondaryActions(
            download = download,
            onAddToPlaylist = { playlistSheetOpen = true },
            onDownload = viewModel::downloadCurrentTrack,
            onRetryDownload = viewModel::retryCurrentTrackDownload,
            onDiscardDownload = viewModel::discardCurrentTrackDownload,
            onOpenQueue = onOpenQueue,
        )
    }

    if (playlistSheetOpen) {
        AddToPlaylistSheet(
            playlists = playlists,
            onDismiss = { playlistSheetOpen = false },
            onSelect = { playlistId ->
                viewModel.addCurrentTrackToPlaylist(playlistId)
                playlistSheetOpen = false
            },
            onCreate = { title ->
                viewModel.addCurrentTrackToNewPlaylist(title)
                playlistSheetOpen = false
            },
        )
    }
}

@Composable
private fun TransportControls(
    state: PlaybackState,
    onShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        ToggleIconButton(
            active = state.shuffleEnabled,
            icon = Icons.Filled.Shuffle,
            contentDescription = stringResource(R.string.cd_shuffle),
            onClick = onShuffle,
        )

        IconButton(onClick = onPrevious, modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget)) {
            Icon(
                imageVector = Icons.Filled.SkipPrevious,
                contentDescription = stringResource(R.string.cd_previous),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }

        Box(contentAlignment = Alignment.Center) {
            // A ring around the button rather than in place of it: the control stays where the
            // thumb expects it, and a track that is only slow to start still looks alive.
            if (state.status == PlaybackStatus.BUFFERING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(PLAY_BUTTON_SIZE + BUFFER_RING_INSET),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = BUFFER_RING_STROKE,
                )
            }
            IconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier
                .size(PLAY_BUTTON_SIZE)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
        ) {
            Icon(
                imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = stringResource(
                    if (state.isPlaying) R.string.cd_pause else R.string.cd_play,
                ),
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(PLAY_ICON_SIZE),
            )
            }
        }

        IconButton(onClick = onNext, modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget)) {
            Icon(
                imageVector = Icons.Filled.SkipNext,
                contentDescription = stringResource(R.string.cd_next),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }

        ToggleIconButton(
            active = state.repeatMode != RepeatMode.OFF,
            icon = if (state.repeatMode == RepeatMode.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
            contentDescription = stringResource(R.string.cd_repeat),
            onClick = onRepeat,
        )
    }
}

/**
 * Second rank of controls: things that change the library rather than the sound. Keeping them off
 * the transport row means a mis-tap while reaching for next never enqueues a download.
 */
@Composable
private fun SecondaryActions(
    download: Download?,
    onAddToPlaylist: () -> Unit,
    onDownload: () -> Unit,
    onRetryDownload: () -> Unit,
    onDiscardDownload: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        LabelledIconButton(
            icon = Icons.Outlined.PlaylistAdd,
            contentDescription = stringResource(R.string.cd_add_to_playlist),
            label = null,
            onClick = onAddToPlaylist,
        )

        DownloadAction(
            download = download,
            onDownload = onDownload,
            onRetry = onRetryDownload,
            onDiscard = onDiscardDownload,
        )

        LabelledIconButton(
            icon = Icons.AutoMirrored.Filled.QueueMusic,
            contentDescription = stringResource(R.string.cd_queue),
            label = null,
            onClick = onOpenQueue,
        )
    }
}

@Composable
private fun DownloadAction(
    download: Download?,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
) {
    when (download?.status) {
        null, DownloadStatus.CANCELLED -> LabelledIconButton(
            icon = Icons.Outlined.Download,
            contentDescription = stringResource(R.string.cd_download),
            label = null,
            onClick = onDownload,
        )

        DownloadStatus.QUEUED, DownloadStatus.RUNNING, DownloadStatus.PAUSED -> LabelledIconButton(
            icon = Icons.Outlined.Downloading,
            contentDescription = stringResource(R.string.cd_download_cancel),
            label = stringResource(
                when (download.status) {
                    DownloadStatus.RUNNING -> R.string.download_running
                    DownloadStatus.PAUSED -> R.string.download_paused
                    else -> R.string.download_queued
                },
            ),
            onClick = onDiscard,
        )

        DownloadStatus.COMPLETED -> LabelledIconButton(
            icon = Icons.Outlined.CheckCircle,
            contentDescription = stringResource(R.string.cd_download_delete),
            label = stringResource(R.string.download_saved),
            onClick = onDiscard,
        )

        DownloadStatus.FAILED -> LabelledIconButton(
            icon = Icons.Outlined.ErrorOutline,
            contentDescription = stringResource(R.string.cd_download_retry),
            label = stringResource(R.string.download_failed),
            onClick = onRetry,
        )
    }
}

@Composable
private fun LabelledIconButton(
    icon: ImageVector,
    contentDescription: String,
    label: String?,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick, modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget)) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
        if (label != null) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(ACTION_LABEL_WIDTH),
            )
        }
    }
}

/**
 * Active state is carried by both the tint and an underline rule, so it survives the monochrome
 * palette where a colour change alone would be nearly invisible.
 */
@Composable
private fun ToggleIconButton(
    active: Boolean,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) {
                    MaterialTheme.colorScheme.onBackground
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (active) {
                Text(
                    text = "—",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

/**
 * The sheet doubles as the create-playlist entry point: a listener who wants to file a track has,
 * far more often than not, no playlist to file it into yet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddToPlaylistSheet(
    playlists: List<Playlist>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onCreate: (String) -> Unit,
) {
    var newTitle by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(
                    start = HakaiTheme.spacing.screenPadding,
                    end = HakaiTheme.spacing.screenPadding,
                    bottom = HakaiTheme.spacing.lg,
                ),
            verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm),
        ) {
            Text(
                text = stringResource(R.string.playlist_add_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            SheetRow(
                icon = Icons.Outlined.PlaylistAdd,
                title = stringResource(R.string.playlist_new),
                onClick = { newTitle = "" },
            )

            if (playlists.isEmpty()) {
                Text(
                    text = stringResource(R.string.playlist_none_yet),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                playlists.forEach { playlist ->
                    SheetRow(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        title = playlist.title,
                        onClick = { onSelect(playlist.id) },
                    )
                }
            }
        }
    }

    val pendingTitle = newTitle
    if (pendingTitle != null) {
        AlertDialog(
            onDismissRequest = { newTitle = null },
            title = { Text(stringResource(R.string.playlist_new)) },
            text = {
                OutlinedTextField(
                    value = pendingTitle,
                    onValueChange = { newTitle = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.playlist_name_hint)) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onCreate(pendingTitle)
                        newTitle = null
                    },
                    enabled = pendingTitle.isNotBlank(),
                ) {
                    Text(stringResource(R.string.action_create))
                }
            },
            dismissButton = {
                TextButton(onClick = { newTitle = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun SheetRow(icon: ImageVector, title: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(HakaiTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private const val ARTWORK_WIDTH_FRACTION = 0.72f
private val PLAY_BUTTON_SIZE = 72.dp
private val BUFFER_RING_INSET = 10.dp
private val BUFFER_RING_STROKE = 3.dp
private val PLAY_ICON_SIZE = 36.dp
private val ACTION_LABEL_WIDTH = 88.dp

/**
 * Now playing in the Stage theme, after the web app: the cover blurred across the whole screen and
 * sinking into black, a large square cover, a thin seek line in the song's own colour, and Up next
 * and Lyrics as tabs underneath.
 */
@Composable
private fun StageNowPlaying(
    state: PlaybackState,
    isFavorite: Boolean,
    download: Download?,
    viewModel: PlaybackViewModel,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
) {
    val track = state.track
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(StageTab.UP_NEXT) }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (track?.thumbnailUrl != null) {
            AsyncImage(
                model = squareCover(track.thumbnailUrl, large = false).url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.6f,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(80.dp) else Modifier),
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.25f), 0.6f to Color.Black.copy(alpha = 0.7f), 1f to Color.Black),
                ),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.cd_back), tint = Color.White, modifier = Modifier.size(30.dp))
                }
                Text(
                    "Now playing",
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge,
                    color = HakaiTheme.colors.textSecondary,
                )
                IconButton(onClick = viewModel::toggleFavorite, enabled = track != null) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(if (isFavorite) R.string.cd_unfavorite else R.string.cd_favorite),
                        tint = Color.White,
                    )
                }
            }

            if (track == null) {
                EmptyState(stringResource(R.string.state_nothing_here))
                return@Column
            }

            Spacer(Modifier.height(16.dp))
            Artwork(
                url = track.thumbnailUrl,
                fallbackText = track.title,
                shape = MaterialTheme.shapes.medium,
                large = true,
                contentDescription = stringResource(R.string.cd_artwork),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .shadow(30.dp, MaterialTheme.shapes.medium),
            )
            Spacer(Modifier.height(28.dp))
            val names = rememberTrackNames(track)
            Text(
                text = names.title,
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = names.artist,
                style = MaterialTheme.typography.titleMedium,
                color = HakaiTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(20.dp))
            StageSeekBar(
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                onSeek = viewModel::seekTo,
                contentDescription = stringResource(R.string.cd_seek_bar),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatDuration(state.positionMs), style = MaterialTheme.typography.labelMedium, color = HakaiTheme.colors.textSecondary)
                Text(formatDuration(state.durationMs), style = MaterialTheme.typography.labelMedium, color = HakaiTheme.colors.textSecondary)
            }
            Spacer(Modifier.height(12.dp))
            TransportControls(
                state = state,
                onShuffle = viewModel::toggleShuffle,
                onPrevious = viewModel::previous,
                onTogglePlayPause = viewModel::togglePlayPause,
                onNext = viewModel::next,
                onRepeat = viewModel::cycleRepeatMode,
            )
            Spacer(Modifier.height(12.dp))
            SecondaryActions(
                download = download,
                onAddToPlaylist = onAddToPlaylist,
                onDownload = viewModel::downloadCurrentTrack,
                onRetryDownload = viewModel::retryCurrentTrackDownload,
                onDiscardDownload = viewModel::discardCurrentTrackDownload,
                onOpenQueue = onOpenQueue,
            )
            Spacer(Modifier.height(24.dp))

            val upcoming = queue.items.drop(queue.currentIndex + 1)
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                StageTab.entries.forEach { entry ->
                    val selected = entry == tab
                    Column(
                        modifier = Modifier
                            .selectable(selected = selected, role = Role.Tab, onClick = { tab = entry })
                            .padding(vertical = 8.dp),
                    ) {
                        Text(
                            text = if (entry == StageTab.UP_NEXT && upcoming.isNotEmpty()) "${entry.label}  ${upcoming.size}" else entry.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) Color.White else HakaiTheme.colors.textSecondary,
                        )
                        Spacer(Modifier.height(6.dp))
                        Box(
                            Modifier
                                .height(2.dp)
                                .width(28.dp)
                                .background(if (selected) Color.White else Color.Transparent),
                        )
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.14f)))
            Spacer(Modifier.height(8.dp))

            when (tab) {
                StageTab.UP_NEXT -> if (upcoming.isEmpty()) {
                    Text(
                        "Similar songs will be added when this one ends.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = HakaiTheme.colors.textSecondary,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    upcoming.take(UP_NEXT_SHOWN).forEachIndexed { offset, item ->
                        TrackRow(
                            track = item.track,
                            onClick = { viewModel.skipToQueueIndex(queue.currentIndex + 1 + offset) },
                            trailing = {
                                IconButton(onClick = { viewModel.removeFromQueue(queue.currentIndex + 1 + offset) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove from queue", tint = HakaiTheme.colors.textSecondary, modifier = Modifier.size(18.dp))
                                }
                            },
                        )
                    }
                    if (upcoming.size > UP_NEXT_SHOWN) {
                        Text(
                            "See the whole queue",
                            style = MaterialTheme.typography.labelLarge,
                            color = HakaiTheme.colors.textSecondary,
                            modifier = Modifier.clickable(onClick = onOpenQueue).padding(vertical = 12.dp),
                        )
                    }
                }
                StageTab.LYRICS -> LyricsSection()
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

private enum class StageTab(val label: String) { UP_NEXT("Up next"), LYRICS("Lyrics") }

private const val UP_NEXT_SHOWN = 15

/** A thin line filled in the playing song's colour; drag or tap anywhere on it to seek. */
@Composable
private fun StageSeekBar(positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit, contentDescription: String) {
    val accent = LocalPlayingAccent.current
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val fraction = dragFraction ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    var width by remember { mutableStateOf(1) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .semantics { this.contentDescription = contentDescription }
            .pointerInput(durationMs) {
                detectTapGestures { offset -> if (durationMs > 0) onSeek((offset.x / width * durationMs).toLong().coerceIn(0, durationMs)) }
            }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { dragFraction = (it.x / width).coerceIn(0f, 1f) },
                    onHorizontalDrag = { change, _ -> dragFraction = (change.position.x / width).coerceIn(0f, 1f) },
                    onDragEnd = {
                        dragFraction?.let { if (durationMs > 0) onSeek((it * durationMs).toLong()) }
                        dragFraction = null
                    },
                    onDragCancel = { dragFraction = null },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)))
        Box(Modifier.fillMaxWidth(fraction).height(4.dp).clip(CircleShape).background(accent))
        Box(
            Modifier
                .offset { IntOffset((fraction * width).toInt() - 7.dp.roundToPx(), 0) }
                .size(14.dp)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}
