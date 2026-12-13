package com.hakai.music.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.PillShape

/**
 * Selection is signalled by an inverted fill and a bold weight together, so the state survives
 * a monochrome palette and colour-blind viewing alike.
 */
@Composable
fun <T> FilterChipRow(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
) {
    LazyRow(
        modifier = modifier,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm),
    ) {
        items(options, key = { label(it) }) { option ->
            val isSelected = option == selected
            Text(
                text = label(option),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    // Stage: the web app's slimmer chips; still a 40dp target.
                    .defaultMinSize(minHeight = if (HakaiTheme.decor.stage) 40.dp else HakaiTheme.spacing.minTouchTarget)
                    .background(
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = PillShape,
                    )
                    .then(if (HakaiTheme.decor.stage) Modifier else Modifier.border(1.dp, MaterialTheme.colorScheme.outline, PillShape))
                    .selectable(
                        selected = isSelected,
                        role = Role.Tab,
                        onClick = { onSelect(option) },
                    )
                    .padding(
                        horizontal = HakaiTheme.spacing.lg,
                        vertical = if (HakaiTheme.decor.stage) HakaiTheme.spacing.sm + 2.dp else HakaiTheme.spacing.md,
                    ),
            )
        }
    }
}
