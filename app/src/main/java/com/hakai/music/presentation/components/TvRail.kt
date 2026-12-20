package com.hakai.music.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.navigation.TopLevelDestination
import com.hakai.music.presentation.theme.HakaiTheme

/** Width the rail takes from the screen, including the edge some televisions cut off. */
val TV_RAIL_WIDTH = 112.dp

/**
 * Navigation on a television: always on the left, one press away from any row. The bar and the
 * strip at the bottom of the phone would sit below lists that a remote has to walk to the end of.
 * The playing song takes the strip's place at the foot of the rail.
 */
@Composable
fun TvRail(
    destinations: List<TopLevelDestination>,
    selected: TopLevelDestination?,
    playing: Track?,
    onSelect: (TopLevelDestination) -> Unit,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(TV_RAIL_WIDTH)
            .background(HakaiTheme.colors.background)
            .padding(start = 24.dp, end = 8.dp, top = 24.dp, bottom = 20.dp)
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        destinations.forEach { destination ->
            val isSelected = destination == selected
            val tint = if (isSelected) Color.White else HakaiTheme.colors.textSecondary
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(destination) })
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(destination.icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
                Text(stringResource(destination.labelRes), color = tint, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        if (playing != null) {
            Column(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenPlayer).padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Artwork(
                    url = playing.thumbnailUrl,
                    fallbackText = playing.title,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.size(56.dp),
                )
                Text(
                    text = rememberTrackNames(playing).title,
                    color = Color.White,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
