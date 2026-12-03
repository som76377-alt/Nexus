package com.nexus.music.catalog

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FederatedSearchTest {
    @Test
    fun sparseExactResultsTriggerOnlyOneFallbackAndDeduplicateIds() = runBlocking {
        val calls = mutableListOf<String>()
        val source = FakeSource { query, _, _ ->
            calls += query
            when (query) {
                "\"rare song title\"" -> SearchPage(listOf(track("abcdefghijk", "Rare Song Title")), null, false)
                "rare song title" -> SearchPage(
                    listOf(track("abcdefghijk", "Rare Song Title"), track("lmnopqrstuv", "Rare Song Title Live")),
                    null,
                    false
                )
                else -> error("Unexpected expanded query: $query")
            }
        }

        val page = AdaptiveSearchSource(source).search("\"rare song title\"", YoutubeSearchScope.EVERYTHING, null)

        assertEquals(listOf("\"rare song title\"", "rare song title"), calls)
        assertEquals(listOf("abcdefghijk", "lmnopqrstuv"), page.items.mapNotNull { it.videoId })
        assertEquals(null, page.nextCursor)
    }

    @Test
    fun enoughExactResultsAvoidFallbackRequests() = runBlocking {
        val calls = mutableListOf<String>()
        val source = FakeSource { query, _, _ ->
            calls += query
            SearchPage((1..8).map { track(videoId(it), "Result $it") }, null, false)
        }

        val page = AdaptiveSearchSource(source).search("a specific four word query", YoutubeSearchScope.EVERYTHING, null)

        assertEquals(listOf("a specific four word query"), calls)
        assertEquals(8, page.items.size)
    }

    @Test
    fun queryPlannerUsesOnlyConservativeFallbacks() {
        assertEquals("rare phrase", SearchQueryPlanner.fallbackQuery("\"rare phrase\""))
        assertEquals("rare obscure concert", SearchQueryPlanner.fallbackQuery("rare obscure concert recording"))
        assertEquals(null, SearchQueryPlanner.fallbackQuery("two words"))
        assertNull(SearchQueryPlanner.fallbackQuery("unrelated search"))
    }

    @Test
    fun providerPageCacheExpiresAndNormalizesQueryCase() = runBlocking {
        var now = 1_000L
        var calls = 0
        val cache = SearchPageCache(ttlMs = 500L, maxEntries = 2) { now }
        val source = CachedSearchSource(
            FakeSource { _, _, _ ->
                calls += 1
                SearchPage(listOf(track("abcdefghijk", "Cached result $calls")), null, false)
            },
            cache
        )

        val first = source.search("Rare Query", YoutubeSearchScope.EVERYTHING, null)
        val cached = source.search("rare query", YoutubeSearchScope.EVERYTHING, null)
        assertEquals(1, calls)
        assertEquals(first.items, cached.items)

        now += 500L
        val refreshed = source.search("rare query", YoutubeSearchScope.EVERYTHING, null)
        assertEquals(2, calls)
        assertEquals("Cached result 2", refreshed.items.single().title)
    }

    @Test
    fun rankerPrefersExactAndStrongTitleMatchesAndPreservesTieOrder() {
        val generic = track("abcdefghijk", "A Train Song")
        val genericTie = track("mnopqrstuvw", "Night Train")
        val live = track("lmnopqrstuv", "Blue Train Live")
        val exact = track("12345678901", "Blue Train")

        val ranked = SearchResultRanker.rank("Blue Train", listOf(generic, live, exact, genericTie))

        assertEquals(listOf(exact, live, generic, genericTie), ranked)
        assertTrue(ranked.first().title == "Blue Train")
    }

    private class FakeSource(
        private val handler: suspend (String, YoutubeSearchScope, SearchCursor?) -> SearchPage
    ) : SearchSource {
        override val provider: StreamProvider = StreamProvider.NEWPIPE
        override suspend fun search(
            query: String,
            scope: YoutubeSearchScope,
            cursor: SearchCursor?
        ): SearchPage = handler(query, scope, cursor)
    }

    private fun track(id: String, title: String): CatalogTrack = CatalogTrack(
        url = "https://www.youtube.com/watch?v=$id",
        title = title,
        artist = "Channel",
        thumbnailUrl = null,
        durationSeconds = 90L,
        viewCount = 20L
    )

    private fun videoId(value: Int): String = value.toString().padStart(11, '0')
}