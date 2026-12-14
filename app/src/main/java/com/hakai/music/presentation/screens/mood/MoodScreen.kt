package com.hakai.music.presentation.screens.mood

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.hakai.music.R
import com.hakai.music.domain.model.MoodPage
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.presentation.components.ErrorState
import com.hakai.music.presentation.components.LoadingState
import com.hakai.music.presentation.components.ScreenHeader
import com.hakai.music.presentation.screens.search.Card
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.LocalChromeInset
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Loading, a page, or failed. */
sealed interface MoodState {
    data object Loading : MoodState
    data class Ready(val page: MoodPage) : MoodState
    data object Failed : MoodState
}

@HiltViewModel
class MoodViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<MoodState>(MoodState.Loading)
    val state: StateFlow<MoodState> = _state.asStateFlow()

    private var params: String? = null

    fun load(params: String) {
        if (this.params == params) return
        this.params = params
        retry()
    }

    fun retry() {
        val current = params ?: return
        viewModelScope.launch {
            _state.value = MoodState.Loading
            _state.value = runCatching { catalogRepository.mood(current) }.getOrNull()
                ?.let { MoodState.Ready(it) } ?: MoodState.Failed
        }
    }
}

/** One mood or genre: YouTube Music's playlists for it, shelf by shelf, as on the web app. */
@Composable
fun MoodScreen(
    params: String,
    title: String,
    onBack: () -> Unit,
    onPlaylistClick: (String) -> Unit,
    viewModel: MoodViewModel = hiltViewModel(),
) {
    LaunchedEffect(params) { viewModel.load(params) }
    val state by viewModel.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = HakaiTheme.spacing.screenPadding),
    ) {
        ScreenHeader(title = title, onBack = onBack)
        when (val current = state) {
            MoodState.Loading -> LoadingState()
            MoodState.Failed -> ErrorState(
                message = stringResource(R.string.error_network_unavailable),
                onRetry = viewModel::retry,
            )
            is MoodState.Ready -> LazyColumn(
                contentPadding = PaddingValues(bottom = 32.dp + LocalChromeInset.current),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                items(current.page.sections, key = { it.title }) { section ->
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = section.title,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = HakaiTheme.colors.textPrimary,
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(section.playlists, key = { it.id }) { playlist ->
                                Card(playlist.title, playlist.author, playlist.thumbnailUrl) { onPlaylistClick(playlist.id) }
                            }
                        }
                    }
                }
            }
        }
    }
}
