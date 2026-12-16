package com.hakai.music.presentation.screens.queue

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
import com.hakai.music.presentation.PlaybackViewModel
import com.hakai.music.presentation.components.EmptyState
import com.hakai.music.presentation.components.ScreenHeader
import com.hakai.music.presentation.components.TrackRow
import com.hakai.music.presentation.components.UpNextModeChips
import com.hakai.music.presentation.components.UpNextModeNote
import com.hakai.music.presentation.theme.HakaiTheme

@Composable
fun QueueScreen(
    onBack: () -> Unit,
    viewModel: PlaybackViewModel = hiltViewModel(),
) {
    val queue by viewModel.queue.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = HakaiTheme.spacing.screenPadding),
    ) {
        ScreenHeader(
            title = stringResource(R.string.cd_queue),
            onBack = onBack,
            trailing = {
                if (queue.items.isNotEmpty()) {
                    TextButton(onClick = viewModel::clearQueue) { Text("Clear") }
                }
            },
        )

        if (queue.items.isEmpty()) {
            EmptyState(stringResource(R.string.state_nothing_here))
            return@Column
        }

        val mode by viewModel.upNextMode.collectAsStateWithLifecycle()
        UpNextModeChips(
            mode = mode,
            track = queue.currentItem?.track,
            onSelect = viewModel::setUpNextMode,
            modifier = Modifier.padding(bottom = HakaiTheme.spacing.md),
        )
        UpNextModeNote(queue.items.drop(queue.currentIndex + 1))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = LIST_BOTTOM_PADDING),
            verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.xs),
        ) {
            itemsIndexed(queue.items, key = { _, item -> item.uid }) { index, item ->
                TrackRow(
                    track = item.track,
                    isCurrent = index == queue.currentIndex,
                    onClick = { viewModel.skipToQueueIndex(index) },
                    trailing = {
                        Row {
                            IconButton(
                                onClick = { viewModel.moveQueueItem(index, index - 1) },
                                enabled = index > 0,
                                modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowUp,
                                    contentDescription = "Move up",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { viewModel.moveQueueItem(index, index + 1) },
                                enabled = index < queue.items.lastIndex,
                                modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowDown,
                                    contentDescription = "Move down",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { viewModel.removeFromQueue(index) },
                                modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Remove from queue",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}

private val LIST_BOTTOM_PADDING = 32.dp
