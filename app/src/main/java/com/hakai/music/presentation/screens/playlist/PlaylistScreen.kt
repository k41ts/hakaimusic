package com.hakai.music.presentation.screens.playlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import com.hakai.music.presentation.components.StageCollectionHeader
import com.hakai.music.presentation.components.StageGlow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.UiState
import com.hakai.music.presentation.components.EmptyState
import com.hakai.music.presentation.components.ErrorState
import com.hakai.music.presentation.components.LoadingState
import com.hakai.music.presentation.components.ScreenHeader
import com.hakai.music.presentation.components.TrackActionsHost
import com.hakai.music.presentation.components.TrackRow
import com.hakai.music.presentation.messageRes
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.LocalChromeInset

@Composable
fun PlaylistScreen(
    playlistId: String,
    isLocal: Boolean,
    onBack: () -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    viewModel: PlaylistViewModel = hiltViewModel(),
) {
    LaunchedEffect(playlistId, isLocal) { viewModel.load(playlistId, isLocal) }
    val state by viewModel.state.collectAsStateWithLifecycle()

    val stage = HakaiTheme.decor.stage
    val loaded = (state as? UiState.Content<Playlist>)?.value
    Box(modifier = Modifier.fillMaxSize()) {
    if (stage) StageGlow(loaded?.tracks?.firstOrNull()?.thumbnailUrl)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = HakaiTheme.spacing.screenPadding),
    ) {
        val playlist = loaded
        ScreenHeader(
            title = if (stage) "" else playlist?.title ?: "Playlist",
            onBack = onBack,
            trailing = {
                if (!stage && !playlist?.tracks.isNullOrEmpty()) {
                    TextButton(onClick = { onPlay(playlist.tracks, 0) }) { Text("Play all") }
                }
            },
        )

        when (val current = state) {
            UiState.Loading -> LoadingState()
            UiState.Empty -> EmptyState(stringResource(R.string.state_nothing_here))
            UiState.Offline -> ErrorState(
                message = stringResource(R.string.error_network_unavailable),
                onRetry = viewModel::retry,
            )

            is UiState.Failed -> ErrorState(
                message = stringResource(current.error.messageRes),
                onRetry = viewModel::retry,
            )

            is UiState.Content -> TrackActionsHost { onTrackMenu ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = LIST_BOTTOM_PADDING + LocalChromeInset.current),
                    verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.xs),
                ) {
                    if (stage) {
                        item(key = "header") {
                            val tracks = current.value.tracks
                            StageCollectionHeader(
                                title = current.value.title,
                                tracks = tracks,
                                imageUrl = tracks.firstOrNull()?.thumbnailUrl,
                                onPlay = { onPlay(tracks, 0) },
                                onShuffle = { if (tracks.isNotEmpty()) onPlay(tracks.shuffled(), 0) },
                            )
                        }
                    }
                    itemsIndexed(current.value.tracks, key = { _, track -> track.id }) { index, track ->
                        TrackRow(
                            track = track,
                            onClick = { onPlay(current.value.tracks, index) },
                            onMenuClick = { onTrackMenu(track, null) },
                        )
                    }
                }
            }
        }
    }
    }
}

private val LIST_BOTTOM_PADDING = 32.dp
