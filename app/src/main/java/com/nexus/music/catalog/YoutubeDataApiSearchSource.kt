package com.nexus.music.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Official YouTube Data API search source. Optional: requires a project API key and quota.
 * Search results contain public video metadata and canonical IDs only, never stream URLs.
 */
class YoutubeDataApiSearchSource(
    apiKey: String,
    private val client: OkHttpClient = DEFAULT_CLIENT,
    private val endpoint: String = SEARCH_ENDPOINT
) : SearchSource {
    override val provider: StreamProvider = StreamProvider.YOUTUBE_DATA_API
    private val apiKey = apiKey.trim()

    init {
        require(this.apiKey.isNotEmpty()) { "YouTube Data API key must not be blank." }
        require(this.apiKey.length <= 256 && this.apiKey.none { it == '\r' || it == '\n' }) {
            "YouTube Data API key has an invalid format."
        }
    }

    override suspend fun search(
        query: String,
        scope: YoutubeSearchScope,
        cursor: SearchCursor?
    ): SearchPage = withContext(Dispatchers.IO) {
        require(query.isNotBlank()) { "Search query must not be blank." }
        val pageToken = cursor?.let {
            require(it.provider == provider) { "YouTube Data API cursor belongs to another source." }
            (it.token as? String)?.takeIf { token -> token.length <= 512 && token.isNotBlank() }
                ?: throw IllegalArgumentException("Invalid YouTube Data API page token.")
        }
        val cacheKey = listOf(
            endpoint,
            apiKey.hashCode().toString(),
            query.trim().lowercase(Locale.ROOT),
            scope.name,
            pageToken.orEmpty()
        ).joinToString("|")
        val now = System.currentTimeMillis()
        pageCache[cacheKey]?.let { cached ->
            if (now - cached.fetchedAtEpochMs < CACHE_TTL_MS) return@withContext cached.page
            pageCache.remove(cacheKey, cached)
        }
        val url = endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet")
            .addQueryParameter("type", "video")
            .addQueryParameter("maxResults", PAGE_SIZE.toString())
            .addQueryParameter("order", "relevance")
            .addQueryParameter("q", query.trim())
            .addQueryParameter("key", apiKey)
            .apply {
                if (scope == YoutubeSearchScope.MUSIC_SONGS) {
                    addQueryParameter("videoCategoryId", MUSIC_CATEGORY_ID)
                }
                if (pageToken != null) addQueryParameter("pageToken", pageToken)
            }
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "Nexus/0.1 (Android; YouTube Data API search)")
            .get()
            .build()
        val body = execute(request)
        val root = runCatching { JSONObject(body) }
            .getOrElse { throw ProviderResponseException("YouTube Data API returned malformed search JSON.", it) }
        val items = root.optJSONArray("items")
        val tracks = buildList {
            if (items != null) for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val id = item.optJSONObject("id")?.optString("videoId")
                    ?.takeIf(JsonApiStreamProviderAdapter::isValidVideoId) ?: continue
                val snippet = item.optJSONObject("snippet") ?: continue
                val thumbnails = snippet.optJSONObject("thumbnails")
                val thumbnail = listOf("maxres", "high", "medium", "default")
                    .firstNotNullOfOrNull { key ->
                        thumbnails?.optJSONObject(key)?.optString("url")
                            ?.takeIf(CatalogUrlValidator::isValidHttpsUrl)
                    }
                val metadata = TrackMetadataNormalizer.normalize(
                    title = snippet.optString("title"),
                    channelTitle = snippet.optString("channelTitle")
                )
                add(CatalogTrack(
                    url = JsonApiStreamProviderAdapter.youtubeUrl(id),
                    title = metadata.title,
                    artist = metadata.artist,
                    thumbnailUrl = thumbnail,
                    durationSeconds = null,
                    viewCount = null,
                    uploader = metadata.uploader
                ))
            }
        }
        val next = root.optString("nextPageToken").takeIf { it.isNotBlank() && it.length <= 512 }
        val page = SearchPage(
            items = tracks,
            nextCursor = next?.let { SearchCursor(provider, it) },
            hasMore = next != null
        )
        pageCache[cacheKey] = CachedPage(now, page)
        if (pageCache.size > MAX_CACHED_PAGES) {
            pageCache.keys.firstOrNull()?.let(pageCache::remove)
        }
        page
    }

    private suspend fun execute(request: Request): String =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val text = response.use {
                            val responseBody = it.body
                                ?: throw IOException("YouTube Data API returned an empty response.")
                            if (!it.isSuccessful) {
                                throw IOException("YouTube Data API search failed with HTTP ${it.code}.")
                            }
                            val source = responseBody.source()
                            if (source.request(MAX_RESPONSE_BYTES + 1L)) {
                                throw IOException("YouTube Data API response exceeded the size limit.")
                            }
                            source.readUtf8()
                        }
                        if (continuation.isActive) continuation.resume(text)
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            })
        }

    private data class CachedPage(val fetchedAtEpochMs: Long, val page: SearchPage)

    private companion object {
        const val SEARCH_ENDPOINT = "https://www.googleapis.com/youtube/v3/search"
        const val PAGE_SIZE = 25
        const val MUSIC_CATEGORY_ID = "10"
        const val MAX_RESPONSE_BYTES = 2_097_152L
        const val CACHE_TTL_MS = 10 * 60 * 1000L
        const val MAX_CACHED_PAGES = 128
        val pageCache = ConcurrentHashMap<String, CachedPage>()
        val DEFAULT_CLIENT = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }
}
