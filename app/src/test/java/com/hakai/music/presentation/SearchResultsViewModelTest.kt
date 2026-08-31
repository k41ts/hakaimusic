package com.hakai.music.presentation

import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.domain.model.Channel
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchPage
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.presentation.screens.search.SearchResultsViewModel
import com.hakai.music.source.fake.FakeMediaSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SearchResultsViewModelTest {

    private class FakeCatalogRepository(
        private val source: FakeMediaSource = FakeMediaSource(catalogue = FakeMediaSource.defaultCatalogue(25), pageSize = 10),
    ) : CatalogRepository {
        var failNextSearch: AppError? = null
        var searchCalls = 0

        override suspend fun suggestions(query: String): List<String> = source.suggestions(query)

        override suspend fun search(query: String, continuation: String?, filter: SearchFilter): SearchPage {
            searchCalls += 1
            failNextSearch?.let {
                failNextSearch = null
                throw AppException(it)
            }
            return source.search(query, continuation, filter)
        }

        override suspend fun getTrack(id: String): Track? = source.getTrack(id)
        override suspend fun getPlaylist(id: String, continuation: String?): Playlist =
            source.getPlaylist(id, continuation)

        override suspend fun getChannel(id: String, continuation: String?): Channel =
            source.getChannel(id, continuation)

        override suspend fun getRelated(id: String, continuation: String?): SearchPage =
            source.getRelated(id, continuation)
    }

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `first page loads into content`() = runTest(dispatcher) {
        val repository = FakeCatalogRepository()
        val viewModel = SearchResultsViewModel(repository)

        viewModel.start("", SearchFilter.ALL)
        testScheduler.advanceUntilIdle()

        val content = (viewModel.state.value as UiState.Content).value
        assertEquals(10, content.results.size)
        assertTrue(content.hasMore)
        assertFalse(content.loadingMore)
    }

    @Test
    fun `loading more appends the next page`() = runTest(dispatcher) {
        val repository = FakeCatalogRepository()
        val viewModel = SearchResultsViewModel(repository)

        viewModel.start("", SearchFilter.ALL)
        testScheduler.advanceUntilIdle()
        viewModel.loadMore()
        testScheduler.advanceUntilIdle()

        val content = (viewModel.state.value as UiState.Content).value
        assertEquals(20, content.results.size)
        assertEquals(content.results.map { it.id }.distinct().size, content.results.size)
    }

    @Test
    fun `the last page clears hasMore`() = runTest(dispatcher) {
        val repository = FakeCatalogRepository()
        val viewModel = SearchResultsViewModel(repository)

        viewModel.start("", SearchFilter.ALL)
        testScheduler.advanceUntilIdle()
        viewModel.loadMore()
        testScheduler.advanceUntilIdle()
        viewModel.loadMore()
        testScheduler.advanceUntilIdle()

        val content = (viewModel.state.value as UiState.Content).value
        assertEquals(25, content.results.size)
        assertFalse(content.hasMore)
    }

    @Test
    fun `a failing first page surfaces the error`() = runTest(dispatcher) {
        val repository = FakeCatalogRepository()
        repository.failNextSearch = AppError.NetworkUnavailable
        val viewModel = SearchResultsViewModel(repository)

        viewModel.start("anything", SearchFilter.ALL)
        testScheduler.advanceUntilIdle()

        assertEquals(AppError.NetworkUnavailable, (viewModel.state.value as UiState.Failed).error)
    }

    @Test
    fun `a failing later page keeps the results already on screen`() = runTest(dispatcher) {
        val repository = FakeCatalogRepository()
        val viewModel = SearchResultsViewModel(repository)

        viewModel.start("", SearchFilter.ALL)
        testScheduler.advanceUntilIdle()

        repository.failNextSearch = AppError.Timeout
        viewModel.loadMore()
        testScheduler.advanceUntilIdle()

        val content = (viewModel.state.value as UiState.Content).value
        assertEquals(10, content.results.size)
        assertFalse(content.hasMore)
    }

    @Test
    fun `an empty result set becomes the empty state`() = runTest(dispatcher) {
        val repository = FakeCatalogRepository()
        val viewModel = SearchResultsViewModel(repository)

        viewModel.start("no-such-track-anywhere", SearchFilter.ALL)
        testScheduler.advanceUntilIdle()

        assertEquals(UiState.Empty, viewModel.state.value)
    }

    @Test
    fun `restarting with the same query does not refetch`() = runTest(dispatcher) {
        val repository = FakeCatalogRepository()
        val viewModel = SearchResultsViewModel(repository)

        viewModel.start("", SearchFilter.ALL)
        testScheduler.advanceUntilIdle()
        viewModel.start("", SearchFilter.ALL)
        testScheduler.advanceUntilIdle()

        assertEquals(1, repository.searchCalls)
    }

    @Test
    fun `track results carry through as tracks`() = runTest(dispatcher) {
        val repository = FakeCatalogRepository()
        val viewModel = SearchResultsViewModel(repository)

        viewModel.start("", SearchFilter.ALL)
        testScheduler.advanceUntilIdle()

        val content = (viewModel.state.value as UiState.Content).value
        assertTrue(content.results.all { it is SearchResult.TrackResult })
    }
}
