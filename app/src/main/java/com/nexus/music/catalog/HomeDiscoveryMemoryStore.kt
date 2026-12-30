package com.nexus.music.catalog

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class HomeDiscoveryMemory(
    val playedArtistWeights: Map<String, Int>,
    val dismissedTrackUrls: Set<String>,
    val dislikedArtists: Set<String>,
    val recommendedTrackUrls: Set<String>
)

/** Pure, reversible feedback transitions shared by persistence and unit tests. */
internal object HomeDiscoveryFeedback {
    fun dismissTrack(memory: HomeDiscoveryMemory, track: CatalogTrack) =
        memory.copy(dismissedTrackUrls = (memory.dismissedTrackUrls + track.url + CatalogTrackDeduplicator.dismissalKeys(track)).takeLast(MAX_TRACKS))

    fun restoreTrack(memory: HomeDiscoveryMemory, track: CatalogTrack) =
        memory.copy(dismissedTrackUrls = memory.dismissedTrackUrls - track.url - CatalogTrackDeduplicator.dismissalKeys(track))

    fun blockArtist(memory: HomeDiscoveryMemory, track: CatalogTrack): HomeDiscoveryMemory {
        val artist = normalizeArtistName(track.artist) ?: return memory
        return memory.copy(dislikedArtists = (memory.dislikedArtists + artist).takeLast(MAX_ARTISTS))
    }

    fun unblockArtist(memory: HomeDiscoveryMemory, track: CatalogTrack): HomeDiscoveryMemory {
        val artist = normalizeArtistName(track.artist) ?: return memory
        return memory.copy(dislikedArtists = memory.dislikedArtists - artist)
    }

    private fun Set<String>.takeLast(limit: Int): Set<String> = toList().takeLast(limit).toSet()
    private const val MAX_ARTISTS = 80
    private const val MAX_TRACKS = 500
}

/** Local-only recommendation memory. Temporary audio stream URLs are never stored. */
internal class HomeDiscoveryMemoryStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "home_discovery_memory_v1",
        Context.MODE_PRIVATE
    )
    private val lock = Any()

    fun snapshot(): HomeDiscoveryMemory = synchronized(lock) { readMemory() }

    fun recordPlayed(track: CatalogTrack) = synchronized(lock) {
        val current = readMemory()
        val weights = current.playedArtistWeights.toMutableMap()
        normalizeArtistName(track.artist)?.let { artist ->
            weights[artist] = ((weights[artist] ?: 0) + 2).coerceAtMost(40)
        }
        writeMemory(current.copy(playedArtistWeights = weights.entries
            .sortedByDescending { it.value }.take(MAX_ARTISTS).associate { it.toPair() }))
    }

    /** Hides one song only; artist feedback is a separate action. */
    fun recordNotInterested(track: CatalogTrack) = synchronized(lock) {
        val current = readMemory()
        writeMemory(HomeDiscoveryFeedback.dismissTrack(current, track))
    }

    fun restoreTrack(track: CatalogTrack) = synchronized(lock) {
        val current = readMemory()
        writeMemory(HomeDiscoveryFeedback.restoreTrack(current, track))
    }

    fun recordArtistBlocked(track: CatalogTrack) = synchronized(lock) {
        val current = readMemory()
        writeMemory(HomeDiscoveryFeedback.blockArtist(current, track))
    }

    fun unblockArtist(track: CatalogTrack) = synchronized(lock) {
        val current = readMemory()
        writeMemory(HomeDiscoveryFeedback.unblockArtist(current, track))
    }

    fun recordRecommended(tracks: List<CatalogTrack>) = synchronized(lock) {
        val current = readMemory()
        val urls = (current.recommendedTrackUrls + tracks.map { it.url }).takeLastSet(MAX_TRACKS)
        writeMemory(current.copy(recommendedTrackUrls = urls))
    }

    private fun readMemory(): HomeDiscoveryMemory = runCatching {
        val root = JSONObject(preferences.getString(KEY, "{}") ?: "{}")
        val weightsJson = root.optJSONObject("played_artist_weights") ?: JSONObject()
        val weights = buildMap {
            val keys = weightsJson.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val weight = weightsJson.optInt(key, 0)
                if (key.isNotBlank() && weight > 0) put(key, weight)
            }
        }
        HomeDiscoveryMemory(
            playedArtistWeights = weights,
            dismissedTrackUrls = root.optJSONArray("dismissed_tracks").toStringSet(),
            // v1 populated disliked_artists as a side effect of Not interested.
            // Those legacy values were not explicit artist blocks and must not survive the split.
            dislikedArtists = if (root.optInt("feedback_schema_version", 1) >= 2) {
                root.optJSONArray("disliked_artists").toStringSet()
            } else emptySet(),
            recommendedTrackUrls = root.optJSONArray("recommended_tracks").toStringSet()
        )
    }.getOrDefault(HomeDiscoveryMemory(emptyMap(), emptySet(), emptySet(), emptySet()))

    private fun writeMemory(memory: HomeDiscoveryMemory) {
        val weights = JSONObject()
        memory.playedArtistWeights.forEach { (artist, weight) -> weights.put(artist, weight) }
        val root = JSONObject()
            .put("feedback_schema_version", 2)
            .put("played_artist_weights", weights)
            .put("dismissed_tracks", memory.dismissedTrackUrls.toJsonArray())
            .put("disliked_artists", memory.dislikedArtists.toJsonArray())
            .put("recommended_tracks", memory.recommendedTrackUrls.toJsonArray())
        preferences.edit().putString(KEY, root.toString()).apply()
    }

    private fun JSONArray?.toStringSet(): Set<String> {
        if (this == null) return emptySet()
        return buildSet {
            for (index in 0 until length()) {
                optString(index).takeIf(String::isNotBlank)?.let(::add)
            }
        }
    }

    private fun Set<String>.toJsonArray(): JSONArray = JSONArray().also { array ->
        forEach { value -> array.put(value) }
    }

    private fun Set<String>.takeLastSet(limit: Int): Set<String> = toList().takeLast(limit).toSet()

    private companion object {
        const val KEY = "state_v1"
        const val MAX_ARTISTS = 80
        const val MAX_TRACKS = 500
    }
}

internal fun normalizeArtistName(value: String?): String? =
    value?.trim()?.lowercase(java.util.Locale.ROOT)
        ?.takeIf { it.isNotEmpty() && it !in setOf("unknown artist", "various artists", "unknown", "n/a") }
