package com.hakai.music.source.fake

import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeMediaSourceTest {

    private val source = FakeMediaSource(catalogue = FakeMediaSource.defaultCatalogue(25), pageSize = 10)

    @Test
    fun `paginates through the catalogue and stops`() = runTest {
        val first = source.search("", null, SearchFilter.ALL)
        assertEquals(10, first.results.size)
        assertNotNull(first.continuation)

        val second = source.search("", first.continuation, SearchFilter.ALL)
        assertEquals(10, second.results.size)

        val third = source.search("", second.continuation, SearchFilter.ALL)
        assertEquals(5, third.results.size)
        assertNull(third.continuation)
    }

    @Test
    fun `pages do not overlap`() = runTest {
        val first = source.search("", null, SearchFilter.ALL)
        val second = source.search("", first.continuation, SearchFilter.ALL)
        val overlap = first.results.map { it.id }.intersect(second.results.map { it.id }.toSet())
        assertTrue(overlap.isEmpty())
    }

    @Test
    fun `search filters by title and artist`() = runTest {
        val page = source.search("Alexiao", null, SearchFilter.ALL)
        assertTrue(page.results.isNotEmpty())
        assertTrue(
            page.results
                .filterIsInstance<SearchResult.TrackResult>()
                .all { it.track.artist == "Alexiao" },
        )
    }

    @Test
    fun `an unknown id resolves to null`() = runTest {
        assertNull(source.getTrack("does-not-exist"))
        assertNotNull(source.getTrack("fake-000"))
    }

    @Test
    fun `related results exclude the seed track`() = runTest {
        val page = source.getRelated("fake-000", null)
        assertTrue(page.results.none { it.id == "fake-000" })
    }
}
