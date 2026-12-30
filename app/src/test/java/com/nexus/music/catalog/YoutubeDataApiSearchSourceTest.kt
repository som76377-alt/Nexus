package com.nexus.music.catalog

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeDataApiSearchSourceTest {
    @Test
    fun parsesCanonicalIdsAndKeepsContinuationToken() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{
          "items":[
            {"id":{"kind":"youtube#video","videoId":"abcdefghijk"},"snippet":{"title":"Exact video","channelTitle":"Artist","thumbnails":{"high":{"url":"https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg"}}}},
            {"id":{"kind":"youtube#video","videoId":"invalid"},"snippet":{"title":"Bad id","channelTitle":"No"}}
          ],
          "nextPageToken":"page-two"
        }"""))
        server.enqueue(MockResponse().setBody("""{"items":[{"id":{"videoId":"lmnopqrstuv"},"snippet":{"title":"Second page","channelTitle":"Channel"}}]}"""))
        server.start()
        try {
            val source = YoutubeDataApiSearchSource("test-key", endpoint=server.url("/youtube/v3/search").toString())
            val first = source.search("rare live performance", YoutubeSearchScope.EVERYTHING, null)
            assertEquals(1, first.items.size)
            assertEquals("https://www.youtube.com/watch?v=abcdefghijk", first.items.single().url)
            assertEquals(null, first.items.single().artist)
            assertEquals("Artist", first.items.single().uploaderName)
            assertTrue(first.hasMore)
            val second = source.search("rare live performance", YoutubeSearchScope.EVERYTHING, first.nextCursor)
            assertEquals("https://www.youtube.com/watch?v=lmnopqrstuv", second.items.single().url)
            val request1 = server.takeRequest()
            val request2 = server.takeRequest()
            assertEquals("rare live performance", request1.requestUrl!!.queryParameter("q"))
            assertEquals("test-key", request1.requestUrl!!.queryParameter("key"))
            assertEquals("25", request1.requestUrl!!.queryParameter("maxResults"))
            assertEquals("page-two", request2.requestUrl!!.queryParameter("pageToken"))
            assertEquals("video", request2.requestUrl!!.queryParameter("type"))
        } finally { server.shutdown() }
    }

    @Test
    fun musicScopeRequestsMusicCategoryAndRejectsCrossProviderCursor() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"items":[]}"""))
        server.start()
        try {
            val source = YoutubeDataApiSearchSource("key", endpoint=server.url("/search").toString())
            source.search("ghazal", YoutubeSearchScope.MUSIC_SONGS, null)
            assertEquals("10", server.takeRequest().requestUrl!!.queryParameter("videoCategoryId"))
            val invalid = SearchCursor(StreamProvider.PIPED, "bad")
            runCatching { source.search("x", YoutubeSearchScope.EVERYTHING, invalid) }
                .onSuccess { throw AssertionError("Expected provider cursor validation.") }
            Unit
        } finally { server.shutdown() }
    }

    @Test
    fun cachesSameQueryAndPageForTenMinutes() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"items":[]}"""))
        server.start()
        try {
            val source = YoutubeDataApiSearchSource("cache-key", endpoint=server.url("/search").toString())
            source.search("cache query", YoutubeSearchScope.EVERYTHING, null)
            source.search("cache query", YoutubeSearchScope.EVERYTHING, null)
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
        Unit
    }

    @Test
    fun rejectsBlankKeyAndValidatesCanonicalVideoIds() {
        runCatching { YoutubeDataApiSearchSource("  ") }
            .onSuccess { throw AssertionError("Blank API key should be rejected.") }
        assertTrue(JsonApiStreamProviderAdapter.isValidVideoId("abcdefghijk"))
        assertFalse(JsonApiStreamProviderAdapter.isValidVideoId("abcdefghij"))
    }
}
