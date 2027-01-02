package com.nexus.music.recommendations

import android.content.Context
import com.nexus.music.catalog.CatalogTrack
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

data class GenreBucket(
    val id: String,
    val label: String,
    val query: String
)

/**
 * Deterministic 60/40 taste/exploration mixer. It preserves upstream relevance order,
 * rotates exploration buckets, and interleaves the two sources.
 */
object RecommendationMixer {
    fun mix(
        tasteTracks: List<CatalogTrack>,
        genreTracks: Map<String, List<CatalogTrack>>,
        seed: Long,
        excludedIds: Set<String>,
        limit: Int = 20
    ): List<CatalogTrack> {
        if (limit <= 0) return emptyList()
        val seen = excludedIds.toMutableSet()
        val seenIdentities = mutableSetOf<String>()
        val taste = tasteTracks.asSequence()
            .filter { track ->
                val identity = com.nexus.music.catalog.TrackMetadataNormalizer.identityKey(track.title, track.artist, track.uploader, track.url)
                track.url.isNotBlank() && track.url !in seen && identity !in seenIdentities
            }
            .distinctBy { com.nexus.music.catalog.TrackMetadataNormalizer.identityKey(it.title, it.artist, it.uploader, it.url) }
            .take((limit * 0.60f).toInt())
            .toList()
            .onEach {
                seen += it.url
                seenIdentities += com.nexus.music.catalog.TrackMetadataNormalizer.identityKey(it.title, it.artist, it.uploader, it.url)
            }

        // Rotate discovery buckets per refresh, but preserve each bucket's relevance
        // ranking. One pick per bucket is attempted before any bucket gets a second.
        val buckets = genreTracks.entries
            .filter { it.key.isNotBlank() && it.value.isNotEmpty() }
            .sortedBy { Random(seed xor it.key.hashCode().toLong()).nextLong() }
            .map { entry -> entry.value.distinctBy { com.nexus.music.catalog.TrackMetadataNormalizer.identityKey(it.title, it.artist, it.uploader, it.url) } }
        val explorationLimit = (limit - taste.size).coerceAtLeast(0)
        val exploration = mutableListOf<CatalogTrack>()
        while (exploration.size < explorationLimit) {
            var added = false
            for (bucket in buckets) {
                if (exploration.size >= explorationLimit) break
                val candidate = bucket.firstOrNull {
                    it.url.isNotBlank() && it.url !in seen &&
                        com.nexus.music.catalog.TrackMetadataNormalizer.identityKey(it.title, it.artist, it.uploader, it.url) !in seenIdentities
                }
                if (candidate != null) {
                    exploration += candidate
                    seen += candidate.url
                    seenIdentities += com.nexus.music.catalog.TrackMetadataNormalizer.identityKey(candidate.title, candidate.artist, candidate.uploader, candidate.url)
                    added = true
                }
            }
            if (!added) break
        }

        // Interleave familiar and exploratory picks (3:2) instead of showing two
        // unrelated blocks. Keep the relevance order supplied by the scoring engine.
        val result = ArrayList<CatalogTrack>(limit)
        var tasteIndex = 0
        var explorationIndex = 0
        while (result.size < limit && (tasteIndex < taste.size || explorationIndex < exploration.size)) {
            repeat(3) {
                if (result.size < limit && tasteIndex < taste.size) result += taste[tasteIndex++]
            }
            repeat(2) {
                if (result.size < limit && explorationIndex < exploration.size) {
                    result += exploration[explorationIndex++]
                }
            }
            if (tasteIndex >= taste.size && explorationIndex < exploration.size) {
                while (result.size < limit && explorationIndex < exploration.size) {
                    result += exploration[explorationIndex++]
                }
            }
            if (explorationIndex >= exploration.size && tasteIndex < taste.size) {
                while (result.size < limit && tasteIndex < taste.size) {
                    result += taste[tasteIndex++]
                }
            }
        }
        return result.take(limit)
    }
}

/** Stores the last 300 displayed track IDs; entries expire after 30 days. */
class RecommendationHistoryStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("nexus_recommendations", Context.MODE_PRIVATE)

    fun shownIds(nowMs: Long = System.currentTimeMillis()): Set<String> {
        val raw = preferences.getString(HISTORY_KEY, null) ?: return emptySet()
        return runCatching {
            val array = JSONArray(raw)
            buildSet {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val url = item.optString("url")
                    val timestamp = item.optLong("time", 0L)
                    if (url.isNotBlank() && timestamp > nowMs - HISTORY_TTL_MS) add(url)
                }
            }
        }.getOrDefault(emptySet())
    }

    fun remember(tracks: List<CatalogTrack>, nowMs: Long = System.currentTimeMillis()) {
        val entries = JSONArray()
        val latest = tracks.asSequence()
            .map { it.url to nowMs }
            .filter { it.first.isNotBlank() }
            .distinctBy { it.first }
            .toList()
        val latestIds = latest.mapTo(mutableSetOf()) { it.first }
        val existing = readHistory()
            .filter { it.second > nowMs - HISTORY_TTL_MS && it.first !in latestIds }
        val merged = (latest + existing).take(MAX_HISTORY)
        merged.forEach { (url, time) ->
            entries.put(JSONObject().put("url", url).put("time", time))
        }
        preferences.edit().putString(HISTORY_KEY, entries.toString()).apply()
    }

    private fun readHistory(): List<Pair<String, Long>> {
        val raw = preferences.getString(HISTORY_KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val url = item.optString("url")
                    if (url.isNotBlank()) add(url to item.optLong("time", 0L))
                }
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val HISTORY_KEY = "shown_tracks_v1"
        const val MAX_HISTORY = 300
        const val HISTORY_TTL_MS = 30L * 24L * 60L * 60L * 1000L
    }
}

/** Six-hour per-bucket result cache; kept separate from playback's audio cache. */
class RecommendationCacheStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("nexus_recommendation_cache", Context.MODE_PRIVATE)

    fun get(bucketId: String, nowMs: Long = System.currentTimeMillis()): List<CatalogTrack>? {
        val key = key(bucketId)
        val storedAt = preferences.getLong(key + "_time", 0L)
        if (storedAt <= 0L || nowMs - storedAt >= CACHE_TTL_MS) return null
        val raw = preferences.getString(key + "_items", null) ?: return null
        return decode(raw).takeIf { it.isNotEmpty() }
    }

    fun put(bucketId: String, tracks: List<CatalogTrack>, nowMs: Long = System.currentTimeMillis()) {
        if (tracks.isEmpty()) return
        preferences.edit()
            .putLong(key(bucketId) + "_time", nowMs)
            .putString(key(bucketId) + "_items", encode(tracks))
            .apply()
    }

    private fun key(id: String) = "bucket_" + id.filter { it.isLetterOrDigit() || it == '_' || it == '-' }

    private fun encode(tracks: List<CatalogTrack>): String {
        val array = JSONArray()
        tracks.take(40).forEach { track ->
            array.put(
                JSONObject()
                    .put("url", track.url)
                    .put("title", track.title)
                    .put("artist", track.artist ?: "")
                    .put("uploader", track.uploader ?: "")
                    .put("thumbnail", track.thumbnailUrl ?: "")
                    .put("duration", track.durationSeconds ?: -1L)
                    .put("views", track.viewCount ?: -1L)
            )
        }
        return array.toString()
    }

    private fun decode(raw: String): List<CatalogTrack> = runCatching {
        val array = JSONArray(raw)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val url = item.optString("url")
                if (!url.startsWith("https://")) continue
                add(
                    CatalogTrack(
                        url = url,
                        title = item.optString("title"),
                        artist = item.optString("artist").takeIf(String::isNotBlank),
                        thumbnailUrl = item.optString("thumbnail").takeIf { it.startsWith("https://") },
                        uploader = item.optString("uploader").takeIf(String::isNotBlank),
                        durationSeconds = item.optLong("duration", -1L).takeIf { it >= 0L },
                        viewCount = item.optLong("views", -1L).takeIf { it >= 0L }
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private companion object {
        const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L
    }
}
