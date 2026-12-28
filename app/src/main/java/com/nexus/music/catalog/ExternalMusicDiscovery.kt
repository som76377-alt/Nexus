package com.nexus.music.catalog

import android.content.Context
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal data class ExternalMusicSourceSettings(
    val lastFmEnabled: Boolean = false,
    val lastFmApiKey: String = "",
    val listenBrainzEnabled: Boolean = false,
    val listenBrainzUsername: String = "",
    val musicBrainzEnabled: Boolean = false
)

internal class ExternalMusicSourceSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "nexus_external_music_sources_v1", Context.MODE_PRIVATE
    )

    fun read() = ExternalMusicSourceSettings(
        lastFmEnabled = prefs.getBoolean("lastfm_enabled", false),
        lastFmApiKey = prefs.getString("lastfm_api_key", "").orEmpty(),
        listenBrainzEnabled = prefs.getBoolean("listenbrainz_enabled", false),
        listenBrainzUsername = prefs.getString("listenbrainz_username", "").orEmpty(),
        musicBrainzEnabled = prefs.getBoolean("musicbrainz_enabled", false)
    )

    fun write(settings: ExternalMusicSourceSettings) {
        prefs.edit()
            .putBoolean("lastfm_enabled", settings.lastFmEnabled)
            .putString("lastfm_api_key", settings.lastFmApiKey.trim())
            .putBoolean("listenbrainz_enabled", settings.listenBrainzEnabled)
            .putString("listenbrainz_username", settings.listenBrainzUsername.trim())
            .putBoolean("musicbrainz_enabled", settings.musicBrainzEnabled)
            .apply()
    }
}

internal data class ExternalTrackCandidate(
    val title: String,
    val artist: String,
    val source: String,
    val confidence: Double,
    val recordingMbid: String? = null
)

internal class ExternalMusicDiscoveryClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .callTimeout(9, TimeUnit.SECONDS)
        .build(),
    private val lastFmBaseUrl: HttpUrl = HttpUrl.Builder().scheme("https").host("ws.audioscrobbler.com").build(),
    private val listenBrainzBaseUrl: HttpUrl = HttpUrl.Builder().scheme("https").host("api.listenbrainz.org").build(),
    private val musicBrainzBaseUrl: HttpUrl = HttpUrl.Builder().scheme("https").host("musicbrainz.org").build()
) {
    @Volatile private var lastMusicBrainzRequestAtMs = 0L
    @Volatile private var externalCacheKey: String? = null
    @Volatile private var externalCacheAtMs = 0L
    @Volatile private var externalCache: List<ExternalTrackCandidate>? = null

    suspend fun discover(
        seeds: List<CatalogTrack>,
        settings: ExternalMusicSourceSettings,
        limit: Int = 18
    ): List<ExternalTrackCandidate> {
        val cacheKey = buildString {
            append(settings.lastFmEnabled).append('|')
            append(settings.lastFmApiKey.hashCode()).append('|')
            append(settings.listenBrainzEnabled).append('|')
            append(settings.listenBrainzUsername).append('|')
            append(settings.musicBrainzEnabled).append('|').append(limit)
            seeds.take(5).forEach { append('|').append(it.title).append('|').append(it.artist.orEmpty()) }
        }
        val now = System.currentTimeMillis()
        val cached = synchronized(this) {
            externalCache?.takeIf {
                externalCacheKey == cacheKey && now - externalCacheAtMs < EXTERNAL_CACHE_TTL_MS
            }
        }
        if (cached != null) return cached
        val result = discoverUncached(seeds, settings, limit)
        if (result.isNotEmpty()) synchronized(this) {
            externalCacheKey = cacheKey
            externalCacheAtMs = System.currentTimeMillis()
            externalCache = result
        }
        return result
    }

    private suspend fun discoverUncached(
        seeds: List<CatalogTrack>,
        settings: ExternalMusicSourceSettings,
        limit: Int = 18
    ): List<ExternalTrackCandidate> = withContext(Dispatchers.IO) {
        val seedTracks = seeds.distinctBy {
            normalizeExternal(it.title) + "|" + normalizeExternal(it.artist.orEmpty())
        }.take(5)
        val hasListenBrainzProfile = settings.listenBrainzEnabled && isValidListenBrainzUsername(settings.listenBrainzUsername)
        if (seedTracks.isEmpty() && !hasListenBrainzProfile) return@withContext emptyList()

        val candidates = coroutineScope {
            val jobs = mutableListOf<kotlinx.coroutines.Deferred<List<ExternalTrackCandidate>>>()
            if (settings.lastFmEnabled && settings.lastFmApiKey.isNotBlank()) {
                seedTracks.take(2).forEach { seed ->
                    jobs += async(Dispatchers.IO) {
                        runCatching { lastFmSimilarTracks(seed, settings.lastFmApiKey, 8) }
                            .getOrDefault(emptyList())
                    }
                }
                seedTracks.mapNotNull { it.artist }.distinct().take(1).forEach { artist ->
                    jobs += async(Dispatchers.IO) {
                        runCatching { lastFmSimilarArtists(artist, settings.lastFmApiKey, 6) }
                            .getOrDefault(emptyList())
                            .map { ExternalTrackCandidate("", it, "Last.fm similar artists", 0.45) }
                    }
                }
            }
            if (hasListenBrainzProfile) {
                jobs += async(Dispatchers.IO) {
                    val recommendations = runCatching {
                        listenBrainzRecommendations(settings.listenBrainzUsername, 20)
                    }.getOrDefault(emptyList())
                    if (recommendations.isEmpty()) emptyList()
                    else runCatching { listenBrainzMetadata(recommendations) }.getOrDefault(emptyList())
                }
            }
            val sourceResults = jobs.awaitAll()
            val mixed = mutableListOf<ExternalTrackCandidate>()
            val maxSize = sourceResults.maxOfOrNull { it.size } ?: 0
            for (index in 0 until maxSize) {
                sourceResults.forEach { source -> source.getOrNull(index)?.let(mixed::add) }
            }
            mixed
        }

        val deduped = candidates.asSequence()
            .filter { it.artist.isNotBlank() && (it.title.isNotBlank() || it.source == "Last.fm similar artists") }
            .distinctBy { normalizeExternal(it.title) + "|" + normalizeExternal(it.artist) }
            .take(limit)
            .toList()

        if (!settings.musicBrainzEnabled) return@withContext deduped
        val firstTrack = deduped.firstOrNull { it.title.isNotBlank() } ?: return@withContext deduped
        if (firstTrack.recordingMbid != null) return@withContext deduped
        val canonical = runCatching { musicBrainzRecording(firstTrack.title, firstTrack.artist) }.getOrNull()
            ?: return@withContext deduped
        val index = deduped.indexOf(firstTrack)
        if (index < 0) return@withContext deduped
        deduped.toMutableList().also { mutable ->
            mutable[index] = firstTrack.copy(
                title = canonical.title,
                artist = canonical.artist,
                recordingMbid = canonical.mbid,
                confidence = maxOf(firstTrack.confidence, canonical.confidence)
            )
        }
    }

    private fun lastFmSimilarTracks(seed: CatalogTrack, apiKey: String, limit: Int): List<ExternalTrackCandidate> {
        val artist = seed.artist?.takeIf(String::isNotBlank) ?: return emptyList()
        val url = lastFmBaseUrl.newBuilder().addPathSegments("2.0/")
            .addQueryParameter("method", "track.getSimilar")
            .addQueryParameter("artist", artist).addQueryParameter("track", seed.title)
            .addQueryParameter("api_key", apiKey).addQueryParameter("format", "json")
            .addQueryParameter("autocorrect", "1").addQueryParameter("limit", limit.toString()).build()
        val tracks = getJson(url, "Last.fm").optJSONObject("similartracks")?.optJSONArray("track") ?: JSONArray()
        return buildList {
            for (i in 0 until tracks.length()) {
                val item = tracks.optJSONObject(i) ?: continue
                val name = item.optString("name").trim()
                val artistName = item.optJSONObject("artist")?.optString("name").orEmpty().trim()
                if (name.isNotBlank() && artistName.isNotBlank()) add(
                    ExternalTrackCandidate(
                        name, artistName, "Last.fm similar tracks",
                        item.optString("match").toDoubleOrNull()?.coerceIn(0.0, 1.0) ?: 0.5
                    )
                )
            }
        }
    }

    private fun lastFmSimilarArtists(artist: String, apiKey: String, limit: Int): List<String> {
        val url = lastFmBaseUrl.newBuilder().addPathSegments("2.0/")
            .addQueryParameter("method", "artist.getSimilar").addQueryParameter("artist", artist)
            .addQueryParameter("api_key", apiKey).addQueryParameter("format", "json")
            .addQueryParameter("autocorrect", "1").addQueryParameter("limit", limit.toString()).build()
        val artists = getJson(url, "Last.fm").optJSONObject("similarartists")?.optJSONArray("artist") ?: JSONArray()
        return buildList {
            for (i in 0 until artists.length()) {
                val name = artists.optJSONObject(i)?.optString("name").orEmpty().trim()
                if (name.isNotBlank()) add(name)
            }
        }
    }

    private fun listenBrainzRecommendations(username: String, limit: Int): List<Pair<String, Double>> {
        val url = listenBrainzBaseUrl.newBuilder()
            .addPathSegments("1/cf/recommendation/user")
            .addPathSegment(username.trim())
            .addPathSegment("recording")
            .addQueryParameter("count", limit.toString()).build()
        val rows = getJson(url, "ListenBrainz").optJSONObject("payload")?.optJSONArray("mbids") ?: JSONArray()
        return buildList {
            for (i in 0 until rows.length()) {
                val mbid = rows.optJSONObject(i)?.optString("recording_mbid").orEmpty()
                val score = rows.optJSONObject(i)?.optDouble("score", 0.0)?.coerceAtLeast(0.0) ?: 0.0
                if (MBID_PATTERN.matches(mbid)) add(mbid to score)
            }
        }
    }

    private fun listenBrainzMetadata(recommendations: List<Pair<String, Double>>): List<ExternalTrackCandidate> {
        if (recommendations.isEmpty()) return emptyList()
        val mbids = recommendations.map { it.first }
        val scores = recommendations.toMap()
        val maxScore = scores.values.maxOrNull()?.takeIf { it > 0.0 } ?: 1.0
        val url = listenBrainzBaseUrl.newBuilder()
            .addPathSegments("1/metadata/recording/")
            .addQueryParameter("recording_mbids", mbids.joinToString(","))
            .addQueryParameter("inc", "artist tag").build()
        val root = getJson(url, "ListenBrainz")
        return buildList {
            mbids.forEach { mbid ->
                val item = root.optJSONObject(mbid) ?: return@forEach
                val recording = item.optJSONObject("recording")
                val title = recording?.optString("name").orEmpty().trim()
                val artist = recording?.optString("artist_credit_name").orEmpty().trim()
                    .ifBlank {
                        item.optJSONObject("artist")?.optJSONArray("artists")
                            ?.optJSONObject(0)?.optString("name").orEmpty().trim()
                    }
                if (title.isNotBlank() && artist.isNotBlank()) add(
                    ExternalTrackCandidate(
                        title, artist, "ListenBrainz collaborative filtering",
                        ((scores[mbid] ?: 0.0) / maxScore).coerceIn(0.0, 1.0), mbid
                    )
                )
            }
        }.sortedByDescending { it.confidence }
    }

    private data class CanonicalRecording(
        val title: String, val artist: String, val mbid: String, val confidence: Double
    )

    @Synchronized
    private fun musicBrainzRecording(title: String, artist: String): CanonicalRecording? {
        val waitMs = (1_100L - (System.currentTimeMillis() - lastMusicBrainzRequestAtMs)).coerceAtLeast(0L)
        if (waitMs > 0L) Thread.sleep(waitMs)
        lastMusicBrainzRequestAtMs = System.currentTimeMillis()
        val query = "recording:\"" + escapeLucene(title) + "\" AND artist:\"" + escapeLucene(artist) + "\""
        val url = musicBrainzBaseUrl.newBuilder().addPathSegments("ws/2/recording")
            .addQueryParameter("query", query).addQueryParameter("fmt", "json")
            .addQueryParameter("limit", "3").build()
        val root = getJson(url, "MusicBrainz")
        val best = root.optJSONArray("recordings")?.optJSONObject(0) ?: return null
        val id = best.optString("id")
        val name = best.optString("title").trim()
        val credits = best.optJSONArray("artist-credit")
        val artistName = credits?.optJSONObject(0)?.optJSONObject("artist")?.optString("name").orEmpty().trim()
        if (!MBID_PATTERN.matches(id) || name.isBlank() || artistName.isBlank()) return null
        val score = best.optInt("score", 0).coerceIn(0, 100)
        if (score < 75) return null
        return CanonicalRecording(name, artistName, id, score / 100.0)
    }

    private fun getJson(url: HttpUrl, service: String): JSONObject {
        val request = Request.Builder().url(url).get().header("Accept", "application/json")
            .header("User-Agent", "NexusAndroid/1.0 (music discovery; https://github.com/som76377-alt/Nexus)")
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException(service + " returned HTTP " + response.code)
            val json = JSONObject(response.body?.string() ?: throw IOException(service + " returned an empty response"))
            if (json.has("error")) throw IOException(service + " API error " + json.opt("error") + ": " + json.optString("message"))
            return json
        }
    }

    private fun escapeLucene(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun normalizeExternal(value: String): String =
        value.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun isValidListenBrainzUsername(value: String): Boolean =
        value.length in 1..64 && value.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }

    private companion object {
        const val EXTERNAL_CACHE_TTL_MS = 6 * 60 * 60 * 1_000L
        val MBID_PATTERN = Regex("(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
