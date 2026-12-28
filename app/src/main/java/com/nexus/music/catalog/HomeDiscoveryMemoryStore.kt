package com.nexus.music.catalog

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import com.nexus.music.recommendations.ListeningSignal

internal data class HomeDiscoveryMemory(
    val playedArtistWeights: Map<String, Int>,
    val dismissedTrackUrls: Set<String>,
    val dislikedArtists: Set<String>,
    val recommendedTrackUrls: Set<String>,
    val likedTerms: Map<String, Int>,
    val dislikedTerms: Map<String, Int>
)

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

    /** Learns only after actual playback progress has been observed, not on a track tap. */
    fun recordListeningSignal(signal: ListeningSignal) = synchronized(lock) {
        val current = readMemory()
        val artist = normalizeArtistName(signal.track.artist)
        val ratio = signal.listenRatio
        val positive = when {
            signal.completed -> 6
            ratio >= 0.75 -> 5
            ratio >= 0.35 -> 2
            else -> 0
        }
        val replayBonus = if (positive > 0 && signal.replayIndex > 1) minOf(3, signal.replayIndex - 1) else 0
        val negative = if (signal.skipped && ratio < 0.25) 3 else 0
        val weights = current.playedArtistWeights.toMutableMap()
        if (artist != null) {
            weights[artist] = ((weights[artist] ?: 0) + positive + replayBonus - negative)
                .coerceIn(0, 100)
        }
        val likedTerms = if (positive > 0 || replayBonus > 0) {
            adjustTerms(current.likedTerms, tasteTerms(signal.track), positive + replayBonus)
        } else current.likedTerms
        val dislikedTerms = if (negative > 0) {
            adjustTerms(current.dislikedTerms, tasteTerms(signal.track), negative)
        } else current.dislikedTerms
        writeMemory(current.copy(
            playedArtistWeights = weights.entries.filter { it.value > 0 }
                .sortedByDescending { it.value }.take(MAX_ARTISTS).associate { it.toPair() },
            likedTerms = likedTerms,
            dislikedTerms = dislikedTerms
        ))
    }

    /** An explicit save is a stronger positive signal than merely starting a track. */
    fun recordSaved(track: CatalogTrack) = synchronized(lock) {
        val current = readMemory()
        val artist = normalizeArtistName(track.artist)
        val weights = current.playedArtistWeights.toMutableMap()
        if (artist != null) weights[artist] = ((weights[artist] ?: 0) + 8).coerceAtMost(100)
        writeMemory(current.copy(
            playedArtistWeights = weights.entries.sortedByDescending { it.value }
                .take(MAX_ARTISTS).associate { it.toPair() },
            likedTerms = adjustTerms(current.likedTerms, tasteTerms(track), 8)
        ))
    }

    fun recordNotInterested(track: CatalogTrack) = synchronized(lock) {
        val current = readMemory()
        val dismissed = (current.dismissedTrackUrls + track.url).takeLastSet(MAX_TRACKS)
        val disliked = normalizeArtistName(track.artist)?.let { current.dislikedArtists + it }
            ?: current.dislikedArtists
        writeMemory(current.copy(
            dismissedTrackUrls = dismissed,
            dislikedArtists = disliked.takeLastSet(MAX_ARTISTS),
            dislikedTerms = adjustTerms(current.dislikedTerms, tasteTerms(track), 8)
        ))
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
            dislikedArtists = root.optJSONArray("disliked_artists").toStringSet(),
            recommendedTrackUrls = root.optJSONArray("recommended_tracks").toStringSet(),
            likedTerms = root.optJSONObject("liked_terms").toIntMap(),
            dislikedTerms = root.optJSONObject("disliked_terms").toIntMap()
        )
    }.getOrDefault(HomeDiscoveryMemory(emptyMap(), emptySet(), emptySet(), emptySet(), emptyMap(), emptyMap()))

    private fun writeMemory(memory: HomeDiscoveryMemory) {
        val weights = JSONObject()
        memory.playedArtistWeights.forEach { (artist, weight) -> weights.put(artist, weight) }
        val root = JSONObject()
            .put("played_artist_weights", weights)
            .put("dismissed_tracks", memory.dismissedTrackUrls.toJsonArray())
            .put("disliked_artists", memory.dislikedArtists.toJsonArray())
            .put("recommended_tracks", memory.recommendedTrackUrls.toJsonArray())
            .put("liked_terms", memory.likedTerms.toJsonObject())
            .put("disliked_terms", memory.dislikedTerms.toJsonObject())
        preferences.edit().putString(KEY, root.toString()).apply()
    }

    private fun JSONObject?.toIntMap(): Map<String, Int> {
        if (this == null) return emptyMap()
        return buildMap {
            val keys = keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = optInt(key, 0)
                if (key.isNotBlank() && value > 0) put(key, value)
            }
        }
    }

    private fun Map<String, Int>.toJsonObject(): JSONObject = JSONObject().also { json ->
        forEach { (term, weight) -> json.put(term, weight) }
    }

    private fun adjustTerms(current: Map<String, Int>, terms: Set<String>, delta: Int): Map<String, Int> {
        if (delta <= 0 || terms.isEmpty()) return current
        return (current + terms.associateWith { ((current[it] ?: 0) + delta).coerceAtMost(100) })
            .entries.sortedByDescending { it.value }.take(MAX_TERMS).associate { it.toPair() }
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
        const val MAX_TERMS = 200
    }
}

internal fun normalizeArtistName(value: String?): String? =
    value?.trim()?.lowercase()
        ?.takeIf { it.isNotEmpty() && it !in setOf("unknown artist", "various artists", "unknown", "n/a") }


/**
 * Open-vocabulary taste descriptors learned from real track metadata. This is deliberately
 * not a fixed genre/mood taxonomy: new useful terms can emerge from what the listener saves
 * and actually listens through.
 */
internal fun tasteTerms(track: CatalogTrack): Set<String> {
    val ignored = setOf(
        "official", "audio", "video", "lyrics", "lyric", "music", "song", "full",
        "hd", "4k", "visualizer", "topic", "feat", "ft", "remaster", "remastered",
        "version", "edit", "live", "from", "the", "and", "with", "for"
    )
    val source = listOfNotNull(track.title, track.artist).joinToString(" ")
    return Regex("[\\p{L}\\p{N}]{3,}")
        .findAll(source.lowercase())
        .map { it.value }
        .filterNot { it in ignored }
        .distinct()
        .take(16)
        .toSet()
}
