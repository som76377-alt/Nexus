package com.nexus.music.recommendations

import com.nexus.music.catalog.CatalogTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class SimilarTrackQuery(val artist: String, val title: String)

/** Optional Last.fm metadata bridge. An empty key disables it without affecting NewPipe. */
internal class LastFmSimilarTrackSource(
    private val apiKey: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(5, TimeUnit.SECONDS)
        .build()
) {
    suspend fun similarTracks(seeds: List<CatalogTrack>, limit: Int = 16): List<SimilarTrackQuery> =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank() || limit <= 0) return@withContext emptyList()
            val result = linkedMapOf<String, SimilarTrackQuery>()
            seeds.asSequence()
                .filter { !it.artist.isNullOrBlank() && it.title.isNotBlank() }
                .distinctBy { it.artist!!.trim().lowercase() + "|" + it.title.trim().lowercase() }
                .take(4)
                .forEach { seed ->
                    if (result.size >= limit) return@forEach
                    val url = okhttp3.HttpUrl.Builder()
                        .scheme("https")
                        .host("ws.audioscrobbler.com")
                        .addPathSegments("2.0/")
                        .addQueryParameter("method", "track.getSimilar")
                        .addQueryParameter("artist", seed.artist!!.trim())
                        .addQueryParameter("track", seed.title.trim())
                        .addQueryParameter("limit", "8")
                        .addQueryParameter("api_key", apiKey)
                        .addQueryParameter("format", "json")
                        .build()
                    val request = Request.Builder().url(url).get().build()
                    try {
                        runInterruptible(Dispatchers.IO) {
                            client.newCall(request).execute().use { response ->
                            if (!response.isSuccessful) return@use
                            val root = JSONObject(response.body?.string().orEmpty())
                            val tracks = root.optJSONObject("similartracks")?.optJSONArray("track")
                                ?: return@use
                            for (index in 0 until tracks.length()) {
                                val item = tracks.optJSONObject(index) ?: continue
                                val title = item.optString("name").trim()
                                val artist = item.optJSONObject("artist")?.optString("name").orEmpty().trim()
                                if (title.isBlank() || artist.isBlank()) continue
                                result.putIfAbsent(
                                    artist.lowercase() + "|" + title.lowercase(),
                                    SimilarTrackQuery(artist, title)
                                )
                                if (result.size >= limit) break
                            }
                        }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Keep successful results from earlier seeds when one request fails.
                    }
                }
            result.values.toList()
        }
}
