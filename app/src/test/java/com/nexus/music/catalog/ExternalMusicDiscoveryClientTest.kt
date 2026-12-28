package com.nexus.music.catalog

import okhttp3.OkHttpClient
import okhttp3.HttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class ExternalMusicDiscoveryClientTest {
    @Test
    fun mergesLastFmAndListenBrainzCandidatesAndCanonicalizesRecording() = runBlocking {
        val mbid = "8f3471b5-7e6a-48da-86a9-c1c07a0f47ae"
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                val query = request.requestUrl?.queryParameter("method")
                return when {
                    path == "/2.0/" && query == "track.getSimilar" -> MockResponse().setBody(
                        """{"similartracks":{"track":[{"name":"Night Drive","artist":{"name":"Example Artist"},"match":"0.91"}]}}"""
                    )
                    path == "/2.0/" && query == "artist.getSimilar" -> MockResponse().setBody(
                        """{"similarartists":{"artist":[{"name":"Adjacent Artist"}]}}"""
                    )
                    path.contains("/1/cf/recommendation/user/") -> MockResponse().setBody(
                        """{"payload":{"mbids":[{"recording_mbid":"$mbid","score":9.2}]}}"""
                    )
                    path == "/1/metadata/recording/" -> MockResponse().setBody(
                        """{"$mbid":{"recording":{"name":"Collaborative Track","artist_credit_name":"Community Artist"}}}"""
                    )
                    path == "/ws/2/recording" -> MockResponse().setBody(
                        """{"recordings":[{"id":"$mbid","title":"Night Drive (Canonical)","score":100,"artist-credit":[{"artist":{"name":"Example Artist"}}]}]}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/")
            val client = ExternalMusicDiscoveryClient(
                http = OkHttpClient(),
                lastFmBaseUrl = base,
                listenBrainzBaseUrl = base,
                musicBrainzBaseUrl = base
            )
            val results = client.discover(
                seeds = listOf(
                    CatalogTrack(
                        url = "https://www.youtube.com/watch?v=seed123",
                        title = "Seed Track",
                        artist = "Seed Artist",
                        thumbnailUrl = null,
                        durationSeconds = 210L,
                        viewCount = null
                    )
                ),
                settings = ExternalMusicSourceSettings(
                    lastFmEnabled = true,
                    lastFmApiKey = "test-key",
                    listenBrainzEnabled = true,
                    listenBrainzUsername = "listener_01",
                    musicBrainzEnabled = true
                )
            )

            assertTrue(results.any { it.title == "Night Drive (Canonical)" && it.recordingMbid == mbid })
            assertTrue(results.any { it.title == "Collaborative Track" && it.source.startsWith("ListenBrainz") })
            assertTrue(results.any { it.artist == "Adjacent Artist" && it.title.isBlank() })
            assertEquals(5, server.requestCount)
            client.discover(
                seeds = listOf(
                    CatalogTrack(
                        url = "https://www.youtube.com/watch?v=seed123",
                        title = "Seed Track",
                        artist = "Seed Artist",
                        thumbnailUrl = null,
                        durationSeconds = 210L,
                        viewCount = null
                    )
                ),
                settings = ExternalMusicSourceSettings(
                    lastFmEnabled = true,
                    lastFmApiKey = "test-key",
                    listenBrainzEnabled = true,
                    listenBrainzUsername = "listener_01",
                    musicBrainzEnabled = true
                )
            )
            assertEquals("Cached results must avoid repeating provider requests", 5, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun disabledProvidersDoNotMakeNetworkRequests() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val base: HttpUrl = server.url("/")
            val client = ExternalMusicDiscoveryClient(
                http = OkHttpClient(),
                lastFmBaseUrl = base,
                listenBrainzBaseUrl = base,
                musicBrainzBaseUrl = base
            )
            val results = client.discover(
                seeds = listOf(
                    CatalogTrack("https://www.youtube.com/watch?v=seed123", "Seed", "Artist", null, 180L, null)
                ),
                settings = ExternalMusicSourceSettings(
                    lastFmEnabled = false,
                    listenBrainzEnabled = false,
                    musicBrainzEnabled = true
                )
            )
            assertTrue(results.isEmpty())
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
