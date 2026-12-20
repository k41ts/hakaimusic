package com.hakai.music.presentation.screens.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.graphics.Color
import com.hakai.music.presentation.theme.PillShape
import com.hakai.music.presentation.theme.tvLeaveWithArrows
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
import com.hakai.music.domain.model.Mood
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.components.FilterChipRow
import com.hakai.music.presentation.components.SectionHeader
import com.hakai.music.presentation.theme.HakaiTheme

@Composable
fun SearchScreen(
    contentPadding: PaddingValues,
    onSubmit: (String, SearchFilter) -> Unit,
    onPlayTrack: (Track) -> Unit = {},
    onPlaylistClick: (String) -> Unit = {},
    onArtistClick: (String) -> Unit = {},
    onMoodClick: (Mood) -> Unit = {},
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(SearchFilter.ALL) }
    val focusRequester = remember { FocusRequester() }
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val explore by viewModel.explore.collectAsStateWithLifecycle()
    var allMoods by rememberSaveable { mutableStateOf(false) }
    // The field is not focused on arrival: with nothing typed the page is Browse all, which the
    // keyboard would cover. A tap on the field brings it up.

    fun submit(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        viewModel.recordSearch(trimmed)
        onSubmit(trimmed, filter)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            // Edge-to-edge means the keyboard overlaps the window rather than resizing it, so the
            // suggestion list would otherwise run on underneath it with its last rows unreachable.
            .imePadding()
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.lg),
    ) {
        val stage = HakaiTheme.decor.stage
        Text(
            text = if (stage) "Search" else "SEARCH",
            style = if (stage) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displayMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )

        OutlinedTextField(
            value = query,
            onValueChange = viewModel::onQueryChange,
            singleLine = true,
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).tvLeaveWithArrows(),
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            placeholder = { Text(stringResource(R.string.nav_search)) },
            shape = if (stage) PillShape else MaterialTheme.shapes.large,
            // Stage: a filled pill with no outline, the web app's search field.
            colors = if (stage) {
                OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = HakaiTheme.colors.elevatedSurface,
                    unfocusedContainerColor = HakaiTheme.colors.elevatedSurface,
                    focusedBorderColor = Color(0xFF444444),
                    unfocusedBorderColor = Color.Transparent,
                )
            } else {
                OutlinedTextFieldDefaults.colors()
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit(query) }),
        )

        FilterChipRow(
            options = SearchFilter.entries,
            selected = filter,
            label = { it.label() },
            onSelect = { filter = it },
            contentPadding = PaddingValues(horizontal = 0.dp),
        )

        // Recents belong to an empty field; once the user is typing, suggestions take the space.
        if (query.isBlank()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (recentSearches.isNotEmpty()) {
                    item(key = "recent-title") {
                        SectionHeader(
                            title = stringResource(R.string.search_recent),
                            actionLabel = stringResource(R.string.search_clear_all),
                            onActionClick = viewModel::clearSearchHistory,
                        )
                    }
                    items(recentSearches, key = { "recent-${it.id}" }) { entry ->
                        RecentSearchRow(
                            query = entry.query,
                            onClick = { submit(entry.query) },
                            onDelete = { viewModel.deleteSearch(entry.id) },
                        )
                    }
                }
                explore?.let { page ->
                    browseAll(page, onPlayTrack, onPlaylistClick, onArtistClick, onMoodClick, allMoods) { allMoods = !allMoods }
                }
            }
        } else {
            Suggestions(
                state = suggestions,
                // Tapping a suggestion is the same act as typing it and pressing search.
                onSelect = ::submit,
            )
        }
    }
}

/**
 * The suggestion strip. It never blocks the field: a failed or empty lookup simply shows nothing
 * to pick from, and the user can still submit whatever they typed.
 */
@Composable
private fun Suggestions(state: SuggestionState, onSelect: (String) -> Unit) {
    when (state) {
        SuggestionState.Idle, SuggestionState.Unavailable -> Unit
        SuggestionState.Loading -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        is SuggestionState.Ready -> LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(state.suggestions, key = { it }) { suggestion ->
                SuggestionRow(suggestion = suggestion, onClick = { onSelect(suggestion) })
            }
        }
    }
}

@Composable
private fun SuggestionRow(suggestion: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = HakaiTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
    ) {
        Icon(
            imageVector = Icons.Outlined.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = suggestion,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun RecentSearchRow(
    query: String,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = HakaiTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
    ) {
        Icon(
            imageVector = Icons.Outlined.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = query,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDelete) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = stringResource(R.string.cd_search_remove_recent),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Spotify's words for the filters, as on the web app. */
private fun SearchFilter.label(): String = when (this) {
    SearchFilter.ALL -> "All"
    SearchFilter.TRACKS -> "Songs"
    SearchFilter.VIDEOS -> "Videos"
    SearchFilter.PLAYLISTS -> "Playlists"
    SearchFilter.CHANNELS -> "Artists"
}
