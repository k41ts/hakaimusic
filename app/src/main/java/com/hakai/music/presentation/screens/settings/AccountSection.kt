package com.hakai.music.presentation.screens.settings

import android.app.Activity
import android.content.ContextWrapper
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.domain.repository.SyncStatus
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.SectionHeader
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.PillShape
import com.hakai.music.presentation.theme.tvFocusRing

/**
 * Account and cloud sync.
 *
 * Deliberately the smallest thing that says what is true: who is signed in, whether the last sync
 * reached the cloud, and how to change either. Signing in is optional everywhere else in the app,
 * and this section is the only place that mentions it.
 */
@Composable
fun AccountSection(viewModel: AccountViewModel = hiltViewModel()) {
    val account by viewModel.account.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val signingIn by viewModel.signingIn.collectAsStateWithLifecycle()
    val error by viewModel.signInError.collectAsStateWithLifecycle()
    // The credential picker is hosted on an Activity, so the section has to find the one it is
    // drawn in rather than take one as a parameter.
    val activity = LocalContext.current.findActivity()

    Column(verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md)) {
        SectionHeader(title = "Account")

        val current = account
        if (current == null) {
            Text(
                text = "Not signed in",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Everything works signed out. Signing in keeps playlists, listening history " +
                    "and recommendation feedback in step across your devices. Downloads always " +
                    "stay on this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = { activity?.let(viewModel::signIn) },
                enabled = viewModel.isAvailable && !signingIn && activity != null,
                modifier = Modifier.tvFocusRing(PillShape),
            ) {
                Text(if (signingIn) "Signing in…" else "Sign in with Google")
            }
            if (!viewModel.isAvailable) {
                Text(
                    text = "Cloud sync is unavailable in this build: no Firebase configuration " +
                        "was bundled.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
            ) {
                Artwork(
                    url = current.photoUrl,
                    fallbackText = current.displayName ?: current.email.orEmpty(),
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier.size(AVATAR_SIZE),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = current.displayName ?: "Signed in",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = current.email.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm),
            ) {
                Text(
                    text = "Cloud sync",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = syncStatus.label(),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .background(
                            color = MaterialTheme.colorScheme.primary,
                            shape = MaterialTheme.shapes.extraLarge,
                        )
                        .padding(horizontal = HakaiTheme.spacing.md, vertical = HakaiTheme.spacing.xs),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm)) {
                OutlinedButton(onClick = viewModel::syncNow) { Text("Sync now") }
                TextButton(onClick = viewModel::signOut) { Text("Sign out") }
            }

            Text(
                text = "Signing out ends the account session only. Your downloads, playlists and " +
                    "listening history stay on this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val message = error
        if (message != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = HakaiTheme.spacing.minTouchTarget),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm),
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::dismissError) { Text("Dismiss") }
            }
        }
    }
}

private fun SyncStatus.label(): String = when (this) {
    SyncStatus.DISABLED -> "Off"
    SyncStatus.IDLE -> "Idle"
    SyncStatus.SYNCING -> "Syncing"
    SyncStatus.SYNCED -> "Synced"
    SyncStatus.FAILED -> "Offline"
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private val AVATAR_SIZE = 48.dp
