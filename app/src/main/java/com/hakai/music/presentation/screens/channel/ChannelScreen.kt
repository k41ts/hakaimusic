package com.hakai.music.presentation.screens.channel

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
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
fun ChannelScreen(
    channelId: String,
    onBack: () -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    onPlaylistClick: (String) -> Unit = {},
    onArtistClick: (String) -> Unit = {},
    viewModel: ChannelViewModel = hiltViewModel(),
) {
    LaunchedEffect(channelId) { viewModel.load(channelId) }
    val state by viewModel.state.collectAsStateWithLifecycle()

    // An artist's page runs edge to edge under its own picture, with its own back button.
    val artist = ((state as? UiState.Content<ChannelContent>)?.value as? ChannelContent.Artist)?.page
    if (artist != null) {
        TrackActionsHost { onTrackMenu ->
            ArtistContent(
                artist = artist,
                onBack = onBack,
                onPlay = onPlay,
                onTrackMenu = onTrackMenu,
                onPlaylistClick = onPlaylistClick,
                onArtistClick = onArtistClick,
            )
        }
        return
    }

    val stage = HakaiTheme.decor.stage
    val loaded = ((state as? UiState.Content<ChannelContent>)?.value as? ChannelContent.Uploads)?.channel
    Box(modifier = Modifier.fillMaxSize()) {
    if (stage) StageGlow(loaded?.avatarUrl ?: loaded?.tracks?.firstOrNull()?.thumbnailUrl)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = HakaiTheme.spacing.screenPadding),
    ) {
        ScreenHeader(
            title = if (stage) "" else loaded?.name ?: "Channel",
            onBack = onBack,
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

            is UiState.Content -> if (loaded != null) TrackActionsHost { onTrackMenu ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = LIST_BOTTOM_PADDING + LocalChromeInset.current),
                    verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.xs),
                ) {
                    if (stage) {
                        item(key = "header") {
                            val tracks = loaded.tracks
                            StageCollectionHeader(
                                title = loaded.name,
                                tracks = tracks,
                                imageUrl = loaded.avatarUrl ?: tracks.firstOrNull()?.thumbnailUrl,
                                onPlay = { onPlay(tracks, 0) },
                                onShuffle = { if (tracks.isNotEmpty()) onPlay(tracks.shuffled(), 0) },
                                round = loaded.avatarUrl != null,
                            )
                        }
                    }
                    itemsIndexed(loaded.tracks, key = { _, track -> track.id }) { index, track ->
                        TrackRow(
                            track = track,
                            onClick = { onPlay(loaded.tracks, index) },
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
