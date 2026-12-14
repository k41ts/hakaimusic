package com.hakai.music.presentation.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.data.update.AppRelease
import com.hakai.music.data.update.AppUpdater
import com.hakai.music.data.update.UpdateState
import com.hakai.music.presentation.components.SectionHeader
import com.hakai.music.presentation.theme.HakaiTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class AppUpdateViewModel @Inject constructor(val updater: AppUpdater) : ViewModel()

/**
 * The update dialog. Lives at the root of the app so it can come up over any screen, and stays
 * up from "Update" through the download to the hand-off to Android's installer.
 */
@Composable
fun AppUpdateDialog(viewModel: AppUpdateViewModel = hiltViewModel()) {
    val updater = viewModel.updater
    val prompt by updater.prompt.collectAsStateWithLifecycle()
    val state by updater.state.collectAsStateWithLifecycle()
    if (!prompt) return

    val release = state.release() ?: return
    AlertDialog(
        onDismissRequest = {
            // Tapping outside while it downloads hides the dialog; the download carries on.
            if (state is UpdateState.Downloading) updater.hidePrompt() else updater.dismiss()
        },
        title = { Text("Update available") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md)) {
                Text(
                    text = "Version ${release.versionName} is out. You have ${updater.currentVersionName}.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (release.notes.isNotBlank()) {
                    Text(
                        text = release.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
                UpdateProgress(state)
            }
        },
        confirmButton = {
            when (val current = state) {
                is UpdateState.Downloading -> TextButton(onClick = updater::hidePrompt) { Text("Hide") }
                is UpdateState.Ready ->
                    TextButton(onClick = { updater.requestInstall(current.file) }) { Text("Install") }
                is UpdateState.Failed -> TextButton(onClick = { updater.download(release) }) { Text("Try again") }
                else -> TextButton(onClick = { updater.download(release) }) { Text("Update") }
            }
        },
        dismissButton = {
            if (state !is UpdateState.Downloading) {
                TextButton(onClick = updater::dismiss) { Text("Later") }
            }
        },
    )
}

/** Version, a check button, and the same progress the dialog shows. */
@Composable
fun AppUpdateSection(viewModel: AppUpdateViewModel = hiltViewModel()) {
    val updater = viewModel.updater
    val state by updater.state.collectAsStateWithLifecycle()

    Column(verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md)) {
        SectionHeader(title = "App updates")
        Text(
            text = "Version ${updater.currentVersionName}",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = when (val current = state) {
                UpdateState.Idle -> "New versions download from GitHub and install over this one. " +
                    "Your library and downloads stay."
                UpdateState.Checking -> "Checking…"
                UpdateState.UpToDate -> "You have the newest version."
                is UpdateState.Available -> "Version ${current.release.versionName} is available."
                is UpdateState.Downloading -> "Downloading version ${current.release.versionName}…"
                is UpdateState.Ready -> "Version ${current.release.versionName} is ready to install."
                is UpdateState.Failed -> current.message
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        UpdateProgress(state)
        Row(
            horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (val current = state) {
                is UpdateState.Available -> Button(onClick = updater::showPrompt) { Text("Update") }
                is UpdateState.Ready ->
                    Button(onClick = { updater.requestInstall(current.file) }) { Text("Install") }
                else -> OutlinedButton(
                    onClick = updater::checkNow,
                    enabled = state !is UpdateState.Checking && state !is UpdateState.Downloading,
                ) { Text("Check for updates") }
            }
        }
    }
}

@Composable
private fun UpdateProgress(state: UpdateState) {
    if (state !is UpdateState.Downloading) return
    val progress = state.progress
    if (progress == null) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.xs)) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Text(
                text = "${(progress * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun UpdateState.release(): AppRelease? = when (this) {
    is UpdateState.Available -> release
    is UpdateState.Downloading -> release
    is UpdateState.Ready -> release
    is UpdateState.Failed -> release
    else -> null
}
