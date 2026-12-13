package com.hakai.music.presentation.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.hakai.music.R
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.theme.HakaiTheme

/**
 * Stage: a collection's first cover blurred into a glow behind its header, sinking to black — the
 * web app's playlist and channel headers. Sits behind the page, at the top.
 */
@Composable
fun StageGlow(imageUrl: String?, modifier: Modifier = Modifier) {
    if (imageUrl == null) return
    Box(modifier = modifier.fillMaxWidth().height(GLOW_HEIGHT)) {
        AsyncImage(
            model = squareCover(imageUrl, large = false).url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = 0.55f,
            modifier = Modifier
                .fillMaxWidth()
                .height(GLOW_HEIGHT)
                .then(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(70.dp) else Modifier),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(GLOW_HEIGHT)
                .background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.2f), 1f to Color.Black)),
        )
    }
}

/** The cover, name and counts of a playlist or channel, with play and shuffle. */
@Composable
fun StageCollectionHeader(
    title: String,
    tracks: List<Track>,
    imageUrl: String?,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    round: Boolean = false,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp)) {
        Artwork(
            url = imageUrl,
            fallbackText = title,
            shape = if (round) CircleShape else MaterialTheme.shapes.medium,
            large = true,
            modifier = Modifier
                .size(COVER)
                .align(Alignment.CenterHorizontally)
                .shadow(24.dp, if (round) CircleShape else MaterialTheme.shapes.medium),
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val minutes = tracks.sumOf { it.durationMs ?: 0L } / 60_000
        val length = when {
            minutes <= 0 -> null
            minutes >= 60 -> "${minutes / 60} h ${minutes % 60} min"
            else -> "$minutes min"
        }
        Text(
            text = listOfNotNull("${tracks.size} ${if (tracks.size == 1) "song" else "songs"}", length).joinToString(", "),
            style = MaterialTheme.typography.bodyMedium,
            color = HakaiTheme.colors.textSecondary,
        )
        if (tracks.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconButton(
                    onClick = onPlay,
                    modifier = Modifier.size(56.dp).clip(CircleShape).background(Color.White),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.cd_play), tint = Color.Black, modifier = Modifier.size(30.dp))
                }
                IconButton(onClick = onShuffle, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Shuffle, contentDescription = stringResource(R.string.cd_shuffle), tint = HakaiTheme.colors.textSecondary)
                }
            }
        }
    }
}

private val GLOW_HEIGHT = 420.dp
private val COVER = 200.dp
