package com.hakai.music.presentation.screens.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.domain.model.Lyrics
import com.hakai.music.domain.model.LyricsLine
import com.hakai.music.presentation.components.SectionHeader
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.tvSheetHandle
import com.hakai.music.presentation.theme.rememberMotionScale

/**
 * The lyrics panel under the transport controls.
 *
 * Collapsed it shows the line that is playing with its neighbours dimmed around it, which is what a
 * listener glances at. Tapping opens the whole sheet, where a line can be tapped to seek — the one
 * thing a synced sheet does that nothing else in the player can.
 *
 * Nothing is drawn at all when there are no lyrics and none were asked for. A track without a sheet
 * is the normal case, not a failure, and it does not deserve a permanent empty box.
 */
@Composable
fun LyricsSection(
    modifier: Modifier = Modifier,
    viewModel: LyricsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val positionMs by viewModel.positionMs.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }

    when (val current = state) {
        LyricsUiState.Off -> Unit

        LyricsUiState.Loading -> LyricsNote(text = "Looking for lyrics…", modifier = modifier)

        LyricsUiState.Unavailable -> LyricsNote(text = "No lyrics for this track.", modifier = modifier)

        is LyricsUiState.Ready -> {
            LyricsPreview(
                lyrics = current.lyrics,
                positionMs = positionMs,
                onExpand = { expanded = true },
                modifier = modifier,
            )
            if (expanded) {
                LyricsSheet(
                    lyrics = current.lyrics,
                    positionMs = positionMs,
                    onSeek = viewModel::seekTo,
                    onRefresh = viewModel::refresh,
                    onDismiss = { expanded = false },
                )
            }
        }
    }
}

@Composable
private fun LyricsNote(text: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        // Stage shows lyrics under a Lyrics tab already.
        if (!HakaiTheme.decor.stage) SectionHeader(title = "Lyrics")
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Three lines: the one playing, and one either side for context. A fixed window rather than a
 * scroller, so the panel never fights the screen's own scrolling.
 */
@Composable
private fun LyricsPreview(
    lyrics: Lyrics,
    positionMs: Long,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeIndex = lyrics.lineIndexAt(positionMs)
    // Before the first line has come round, show the opening of the song rather than nothing.
    val centre = activeIndex ?: 0
    val window = (centre - 1..centre + 1).filter { it in lyrics.lines.indices }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = PANEL_ALPHA))
            .clickable(onClick = onExpand)
            .padding(HakaiTheme.spacing.md)
            .semantics { contentDescription = "Lyrics. Open the full sheet." },
        verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (lyrics.synced) "Lyrics" else "Lyrics (not synced)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = lyrics.source,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        window.forEach { index ->
            LyricsLineText(
                line = lyrics.lines[index],
                active = lyrics.synced && index == activeIndex,
                textAlign = TextAlign.Start,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyricsSheet(
    lyrics: Lyrics,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    val activeIndex = lyrics.lineIndexAt(positionMs)

    // Follow the song. Scrolling to a line a little above centre is what keeps the next few lines
    // visible, which is the part a reader is actually looking at.
    val motionScale = rememberMotionScale()
    LaunchedEffect(activeIndex, motionScale) {
        val target = activeIndex ?: return@LaunchedEffect
        val item = (target - LEAD_LINES).coerceAtLeast(0)
        // With animations turned off system-wide, the sheet still follows the song — it just jumps
        // to the line instead of gliding to it.
        if (motionScale == 0f) listState.scrollToItem(item) else listState.animateScrollToItem(item)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, dragHandle = tvSheetHandle()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = HakaiTheme.spacing.screenPadding),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Lyrics · ${lyrics.source}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                IconButton(onClick = onRefresh) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Look for a different sheet",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = SHEET_MAX_HEIGHT.dp),
                verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
                contentPadding = PaddingValues(vertical = HakaiTheme.spacing.md),
            ) {
                itemsIndexed(lyrics.lines) { index, line ->
                    val start = line.startMs
                    LyricsLineText(
                        line = line,
                        active = index == activeIndex,
                        textAlign = TextAlign.Start,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (start == null) {
                                    Modifier
                                } else {
                                    Modifier.clickable { onSeek(start) }
                                },
                            )
                            .heightIn(min = HakaiTheme.spacing.minTouchTarget),
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricsLineText(
    line: LyricsLine,
    active: Boolean,
    textAlign: TextAlign,
    modifier: Modifier = Modifier,
) {
    val colour by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.onBackground
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = INACTIVE_ALPHA)
        },
        label = "lyricsLineColour",
    )
    Column(modifier = modifier) {
        val stage = HakaiTheme.decor.stage
        Text(
            text = line.text,
            // Stage: large bold lines, dimmed around the one being sung, as the web app sets them.
            style = if (stage) MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp) else MaterialTheme.typography.bodyLarge,
            fontWeight = if (stage) FontWeight.Bold else if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = colour,
            textAlign = textAlign,
        )
        // The reading sits under the line it reads, never in place of it.
        line.romanized?.let { reading ->
            Text(
                text = reading,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = INACTIVE_ALPHA),
                textAlign = textAlign,
            )
        }
    }
}

private const val PANEL_ALPHA = 0.4f
private const val INACTIVE_ALPHA = 0.6f
private const val LEAD_LINES = 2
private const val SHEET_MAX_HEIGHT = 480
