package com.nexus.music.catalog

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdapterSearchSourceTest {
    @Test
    fun forwardsProviderCursorAndReturnsSubsequentPage() = runTest {
        val first = track("abcdefghijk", "First")
        val second = track("lmnopqrstuv", "Second")
        val adapter = PagedFakeAdapter(first, second)
        val source = AdapterSearchSource(adapter)

        val firstPage = source.search("ambient", YoutubeSearchScope.EVERYTHING, null)
        assertEquals(listOf(first), firstPage.items)
        assertTrue(firstPage.hasMore)
        assertEquals(StreamProvider.NEWPIPE, firstPage.nextCursor?.provider)

        val secondPage = source.search("ambient", YoutubeSearchScope.EVERYTHING, firstPage.nextCursor)
        assertEquals(listOf(second), secondPage.items)
        assertFalse(secondPage.hasMore)
        assertEquals(2, adapter.pageCalls)
    }

    private class PagedFakeAdapter(
        private val first: CatalogTrack,
        private val second: CatalogTrack
    ) : StreamProviderAdapter, SearchPageProvider {
        override val provider = StreamProvider.NEWPIPE
        var pageCalls = 0

        override suspend fun search(
            query: String,
            scope: YoutubeSearchScope
        ): List<CatalogTrack> = listOf(first)

        override suspend fun searchPage(
            query: String,
            scope: YoutubeSearchScope,
            cursor: SearchCursor?
        ): SearchPage {
            pageCalls++
            return if (cursor == null) {
                SearchPage(listOf(first), SearchCursor(provider, "next"), true)
            } else {
                assertEquals(provider, cursor.provider)
                assertEquals("next", cursor.token)
                SearchPage(listOf(second), null, false)
            }
        }

        override suspend fun resolveAudio(videoUrl: String): ResolvedAudio {
            throw UnsupportedOperationException("Not used by this test.")
        }
    }

    private fun track(id: String, title: String) = CatalogTrack(
        url = "https://www.youtube.com/watch?v=$id",
        title = title,
        artist = "Artist",
        thumbnailUrl = null,
        durationSeconds = 120L,
        viewCount = null
    )
}
