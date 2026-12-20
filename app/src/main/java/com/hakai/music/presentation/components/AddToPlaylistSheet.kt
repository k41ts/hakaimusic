package com.hakai.music.presentation.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.hakai.music.R
import com.hakai.music.domain.model.Playlist
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.LocalIsTv
import com.hakai.music.presentation.theme.tvSheetHandle
import androidx.compose.material3.rememberModalBottomSheetState

/**
 * Picks a playlist to add to, or names a new one. Shared by Now playing and every song's ⋯ menu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet(
    playlists: List<Playlist>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onCreate: (String) -> Unit,
) {
    var newTitle by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = LocalIsTv.current),
        dragHandle = tvSheetHandle(),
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
