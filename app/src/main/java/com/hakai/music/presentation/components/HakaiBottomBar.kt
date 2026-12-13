package com.hakai.music.presentation.components

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hakai.music.presentation.navigation.TopLevelDestination
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.PillShape

/**
 * The floating navigation pill from the layout reference. The selected item is filled with the
 * inverse surface, which reads as selected in both the light and the dark monochrome scheme.
 */
@Composable
fun HakaiBottomBar(
    destinations: List<TopLevelDestination>,
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (HakaiTheme.decor.stage) {
        StageBottomBar(destinations, selected, onSelect, modifier)
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(PillShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outline, PillShape)
            .padding(HakaiTheme.spacing.xs),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        destinations.forEach { destination ->
            val isSelected = destination == selected
            val label = stringResource(destination.labelRes)
            Icon(
                imageVector = destination.icon,
                contentDescription = label,
                tint = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .size(HakaiTheme.spacing.minTouchTarget)
                    .clip(PillShape)
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                    )
                    .selectable(
                        selected = isSelected,
                        role = Role.Tab,
                        onClick = { onSelect(destination) },
                    )
                    .padding(HakaiTheme.spacing.md),
            )
        }
    }
}

/** Stage: a flat black bar across the width under a 1px rule, icon over label, the web app's tabs. */
@Composable
private fun StageBottomBar(
    destinations: List<TopLevelDestination>,
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    modifier: Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().background(HakaiTheme.colors.background).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(HakaiTheme.colors.border))
        Row(modifier = Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            destinations.forEach { destination ->
                val isSelected = destination == selected
                val tint = if (isSelected) HakaiTheme.colors.textPrimary else StageFaint
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(destination) })
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(imageVector = destination.icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
                    Text(text = stringResource(destination.labelRes), color = tint, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1)
                }
            }
        }
    }
}

private val StageFaint = androidx.compose.ui.graphics.Color(0xFF949494)
