package com.hakai.music.presentation.screens.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.playback.SleepTimer
import com.hakai.music.playback.SleepTimerState
import com.hakai.music.presentation.theme.HakaiTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay

@HiltViewModel
class SleepTimerViewModel @Inject constructor(val timer: SleepTimer) : ViewModel()

private val MINUTES = listOf(15, 30, 45, 60)

/** "Sleep" beside Queue: pauses after a while, or when this song ends. */
@Composable
internal fun SleepTimerAction(labelled: Boolean, viewModel: SleepTimerViewModel = hiltViewModel()) {
    val state by viewModel.timer.state.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }

    // The label counts down by the minute while a timer runs.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state) {
        while (state is SleepTimerState.At) {
            now = System.currentTimeMillis()
            delay(TICK_MS)
        }
    }
    val label = when (val current = state) {
        SleepTimerState.Off -> "Sleep"
        is SleepTimerState.EndOfSong -> "End of song"
        is SleepTimerState.At -> "${((current.endsAtMillis - now + 59_999) / 60_000).coerceAtLeast(1)} min"
    }

    LabelledIconButton(
        icon = Icons.Outlined.Bedtime,
        contentDescription = if (state == SleepTimerState.Off) "Sleep timer" else "Sleep timer: $label",
        label = if (labelled) label else null,
        onClick = { choosing = true },
    )

    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("Sleep timer") },
            text = {
                Column {
                    MINUTES.forEach { minutes ->
                        Option(if (minutes == 60) "1 hour" else "$minutes minutes") {
                            viewModel.timer.startMinutes(minutes)
                            choosing = false
                        }
                    }
                    Option("End of this song") {
                        viewModel.timer.startEndOfSong()
                        choosing = false
                    }
                }
            },
            confirmButton = {
                if (state != SleepTimerState.Off) {
                    TextButton(onClick = {
                        viewModel.timer.cancel()
                        choosing = false
                    }) { Text("Turn off") }
                }
            },
            dismissButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Option(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = HakaiTheme.colors.textPrimary,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
    )
}

private const val TICK_MS = 20_000L
