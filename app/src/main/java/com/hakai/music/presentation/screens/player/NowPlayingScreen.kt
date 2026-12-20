package com.hakai.music.presentation.screens.player

import com.hakai.music.presentation.components.rememberDownloadAction
import com.hakai.music.presentation.components.CoverWash
import androidx.compose.runtime.key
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
import com.hakai.music.presentation.components.UpNextModeChips
import com.hakai.music.presentation.components.UpNextModeNote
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
import com.hakai.music.domain.model.UpNextMode
import com.hakai.music.domain.model.PlaybackStatus
import com.hakai.music.domain.model.Download
import com.hakai.music.domain.model.DownloadStatus
import com.hakai.music.domain.model.PlaybackState
import com.hakai.music.domain.model.RepeatMode
import com.hakai.music.domain.model.Playlist
import com.hakai.music.presentation.PlaybackViewModel
import com.hakai.music.presentation.components.AddToPlaylistSheet
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.rememberTrackNames
import com.hakai.music.presentation.components.EmptyState
import com.hakai.music.presentation.components.ScreenHeader
import com.hakai.music.presentation.components.WaveformSeekBar
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.LocalIsTv
import com.hakai.music.domain.model.Track
import androidx.compose.foundation.layout.fillMaxHeight
import com.hakai.music.presentation.theme.tvFocusRing
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type

@Composable
fun NowPlayingScreen(
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    viewModel: PlaybackViewModel = hiltViewModel(),
) {
    // Stage reads the position only in the few composables that show it (see StageNowPlaying), so
    // it branches before this screen subscribes to the twice-a-second playback state.
    if (HakaiTheme.decor.stage) {
        StageNowPlaying(viewModel = viewModel, onBack = onBack, onOpenQueue = onOpenQueue)
        return
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isFavorite by viewModel.isCurrentTrackFavorite.collectAsStateWithLifecycle()
    val download by viewModel.currentTrackDownload.collectAsStateWithLifecycle()
    val playlists by viewModel.localPlaylists.collectAsStateWithLifecycle()
    var playlistSheetOpen by remember { mutableStateOf(false) }

    Column(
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
            onDownload = rememberDownloadAction(viewModel::downloadCurrentTrack),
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
    playFocus: FocusRequester? = null,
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
            modifier = (if (playFocus != null) Modifier.focusRequester(playFocus) else Modifier)
                .tvFocusRing(CircleShape)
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
    labelled: Boolean = false,
    leading: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        leading()

        LabelledIconButton(
            icon = Icons.Outlined.PlaylistAdd,
            contentDescription = stringResource(R.string.cd_add_to_playlist),
            label = if (labelled) "Add to playlist" else null,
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
            label = if (labelled) "Queue" else null,
            onClick = onOpenQueue,
        )

        SleepTimerAction(labelled = labelled)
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
            label = if (HakaiTheme.decor.stage) "Download" else null,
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
internal fun LabelledIconButton(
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
    viewModel: PlaybackViewModel,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    // Only things that change with the song are read here. The position, which changes twice a
    // second, is read by StageProgress and StageTransport alone, so the cover, the wash behind it
    // and the lists below are not redrawn on every tick.
    val track by viewModel.currentTrack.collectAsStateWithLifecycle()
    val isFavorite by viewModel.isCurrentTrackFavorite.collectAsStateWithLifecycle()
    val download by viewModel.currentTrackDownload.collectAsStateWithLifecycle()
    val playlists by viewModel.localPlaylists.collectAsStateWithLifecycle()
    var playlistSheetOpen by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(StageTab.UP_NEXT) }
    val current = track

    val tv = LocalIsTv.current
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(tv, current != null) { if (tv && current != null) playFocus.requestFocus() }

    val controls: @Composable ColumnScope.() -> Unit = {
        StageProgress(viewModel)
        Spacer(Modifier.height(12.dp))
        StageTransport(viewModel, playFocus.takeIf { tv })
        Spacer(Modifier.height(12.dp))
        SecondaryActions(
            download = download,
            onAddToPlaylist = { playlistSheetOpen = true },
            onDownload = rememberDownloadAction(viewModel::downloadCurrentTrack),
            onRetryDownload = viewModel::retryCurrentTrackDownload,
            onDiscardDownload = viewModel::discardCurrentTrackDownload,
            onOpenQueue = onOpenQueue,
            labelled = true,
            leading = {
                if (tv) {
                    LabelledIconButton(
                        icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(if (isFavorite) R.string.cd_unfavorite else R.string.cd_favorite),
                        label = "Favourite",
                        onClick = viewModel::toggleFavorite,
                    )
                }
            },
        )
        Spacer(Modifier.height(24.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            StageTab.entries.forEach { entry ->
                val selected = entry == tab
                Column(
                    modifier = Modifier
                        .selectable(selected = selected, role = Role.Tab, onClick = { tab = entry })
                        .padding(vertical = 8.dp, horizontal = if (tv) 8.dp else 0.dp),
                ) {
                    Text(
                        text = entry.label,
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
            StageTab.UP_NEXT -> StageUpNext(viewModel, onOpenQueue)
            StageTab.LYRICS -> LyricsSection()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (current?.thumbnailUrl != null) {
            CoverWash(current.thumbnailUrl, alpha = 0.6f, modifier = Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.25f), 0.6f to Color.Black.copy(alpha = 0.7f), 1f to Color.Black),
                ),
            )
        }

        if (tv && current != null) {
            TvNowPlaying(current, controls)
        } else Column(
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
                IconButton(onClick = viewModel::toggleFavorite, enabled = current != null) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(if (isFavorite) R.string.cd_unfavorite else R.string.cd_favorite),
                        tint = Color.White,
                    )
                }
            }

            if (current == null) {
                EmptyState(stringResource(R.string.state_nothing_here))
                return@Column
            }

            Spacer(Modifier.height(16.dp))
            Artwork(
                url = current.thumbnailUrl,
                fallbackText = current.title,
                shape = MaterialTheme.shapes.medium,
                large = true,
                contentDescription = stringResource(R.string.cd_artwork),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .shadow(30.dp, MaterialTheme.shapes.medium),
            )
            Spacer(Modifier.height(28.dp))
            val names = rememberTrackNames(current)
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
            controls()
            Spacer(Modifier.height(32.dp))
        }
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

/** Television: the cover and the song on the left, everything the remote can reach on the right. */
@Composable
private fun TvNowPlaying(track: Track, controls: @Composable ColumnScope.() -> Unit) {
    val names = rememberTrackNames(track)
    Row(
        modifier = Modifier.fillMaxSize().padding(start = 24.dp, end = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(40.dp),
    ) {
        Column(
            modifier = Modifier.width(TV_COVER_SIZE).fillMaxHeight(),
            verticalArrangement = Arrangement.Center,
        ) {
            Artwork(
                url = track.thumbnailUrl,
                fallbackText = track.title,
                shape = MaterialTheme.shapes.medium,
                large = true,
                contentDescription = stringResource(R.string.cd_artwork),
                modifier = Modifier.fillMaxWidth().aspectRatio(1f).shadow(30.dp, MaterialTheme.shapes.medium),
            )
            Spacer(Modifier.height(20.dp))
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
        }
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 40.dp, horizontal = 8.dp),
            content = controls,
        )
    }
}

private val TV_COVER_SIZE = 280.dp

/** The seek line and the two times: the part of the screen that moves with the song. */
@Composable
private fun StageProgress(viewModel: PlaybackViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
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
}

@Composable
private fun StageTransport(viewModel: PlaybackViewModel, playFocus: FocusRequester? = null) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    TransportControls(
        state = state,
        onShuffle = viewModel::toggleShuffle,
        onPrevious = viewModel::previous,
        onTogglePlayPause = viewModel::togglePlayPause,
        onNext = viewModel::next,
        onRepeat = viewModel::cycleRepeatMode,
        playFocus = playFocus,
    )
}

@Composable
private fun StageUpNext(viewModel: PlaybackViewModel, onOpenQueue: () -> Unit) {
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    val mode by viewModel.upNextMode.collectAsStateWithLifecycle()
    val upcoming = queue.items.drop(queue.currentIndex + 1)
    UpNextModeChips(
        mode = mode,
        track = queue.currentItem?.track,
        onSelect = viewModel::setUpNextMode,
        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
    )
    UpNextModeNote(upcoming)
    if (upcoming.isEmpty()) {
        Text(
            if (mode == UpNextMode.ARTIST) "More by this artist is on its way." else "Similar songs are on their way.",
            style = MaterialTheme.typography.bodyMedium,
            color = HakaiTheme.colors.textSecondary,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        return
    }
    upcoming.take(UP_NEXT_SHOWN).forEachIndexed { offset, item ->
        key(item.uid) {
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
    }
    if (upcoming.size > UP_NEXT_SHOWN) {
        Text(
            "See all ${upcoming.size} in the queue",
            style = MaterialTheme.typography.labelLarge,
            color = HakaiTheme.colors.textSecondary,
            modifier = Modifier.clickable(onClick = onOpenQueue).padding(vertical = 12.dp),
        )
    }
}

private enum class StageTab(val label: String) { UP_NEXT("Up next"), LYRICS("Lyrics") }

private const val UP_NEXT_SHOWN = 15
private const val TV_SEEK_MS = 10_000L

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
            .then(
                if (LocalIsTv.current) {
                    Modifier
                        .tvFocusRing(CircleShape)
                        .onKeyEvent { event ->
                            val step = when (event.key) {
                                Key.DirectionLeft -> -TV_SEEK_MS
                                Key.DirectionRight -> TV_SEEK_MS
                                else -> return@onKeyEvent false
                            }
                            if (event.type == KeyEventType.KeyDown && durationMs > 0) {
                                onSeek((positionMs + step).coerceIn(0, durationMs))
                            }
                            true
                        }
                        .focusable()
                } else {
                    Modifier
                },
            )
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
