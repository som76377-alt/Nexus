package com.nexus.music.catalog

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class HomeDiscoveryMemory(
    val playedArtistWeights: Map<String, Int>,
    val dismissedTrackUrls: Set<String>,
    val dismissedTrackIdentityKeys: Set<String>,
    val dislikedArtists: Set<String>,
    val recommendedTrackUrls: Set<String>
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

    /** Hides exactly this upload; it never changes the artist-level preference. */
    fun recordNotInterested(track: CatalogTrack) = synchronized(lock) {
        val current = readMemory()
        val dismissed = (current.dismissedTrackUrls + track.url).takeLastSet(MAX_TRACKS)
        val identity = TrackMetadataNormalizer.identityKey(track.title, track.artist, track.uploader, track.url)
        val identities = (current.dismissedTrackIdentityKeys + identity).takeLastSet(MAX_TRACKS)
        writeMemory(current.copy(dismissedTrackUrls = dismissed, dismissedTrackIdentityKeys = identities))
    }

    /** Artist blocking is a separate, explicit action. */
    fun recordBlockArtist(track: CatalogTrack): Boolean = synchronized(lock) {
        val artist = normalizeArtistName(track.artist) ?: return@synchronized false
        val current = readMemory()
        writeMemory(current.copy(dislikedArtists = (current.dislikedArtists + artist).takeLastSet(MAX_ARTISTS)))
        true
    }

    fun undoNotInterested(track: CatalogTrack) = synchronized(lock) {
        val current = readMemory()
        writeMemory(current.copy(dismissedTrackUrls = current.dismissedTrackUrls - track.url, dismissedTrackIdentityKeys = current.dismissedTrackIdentityKeys - TrackMetadataNormalizer.identityKey(track.title, track.artist, track.uploader, track.url)))
    }

    fun undoBlockArtist(track: CatalogTrack): Boolean = synchronized(lock) {
        val artist = normalizeArtistName(track.artist) ?: return@synchronized false
        val current = readMemory()
        writeMemory(current.copy(dislikedArtists = current.dislikedArtists - artist))
        true
    }

    fun isNotInterested(track: CatalogTrack): Boolean = synchronized(lock) {
        track.url in readMemory().dismissedTrackUrls
    }

    fun isArtistBlocked(track: CatalogTrack): Boolean = synchronized(lock) {
        normalizeArtistName(track.artist)?.let { it in readMemory().dislikedArtists } == true
    }

    fun recordRecommended(tracks: List<CatalogTrack>) = synchronized(lock) {
        val current = readMemory()
        val urls = (current.recommendedTrackUrls + tracks.map { it.url }).takeLastSet(MAX_TRACKS)
        writeMemory(current.copy(recommendedTrackUrls = urls))
    }

    private fun readMemory(): HomeDiscoveryMemory = runCatching {
        val root = JSONObject(preferences.getString(KEY, "{}") ?: "{}")
        val legacyArtistDismissals = root.optInt("schema_version", 1) < 2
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
            dismissedTrackIdentityKeys = root.optJSONArray("dismissed_track_identity_keys").toStringSet(),
            // v1 conflated "Not interested" with artist blocking. No explicit block action
            // existed in v1, so clear those inferred blocks rather than preserve false positives.
            dislikedArtists = if (legacyArtistDismissals) emptySet()
                else root.optJSONArray("disliked_artists").toStringSet(),
            recommendedTrackUrls = root.optJSONArray("recommended_tracks").toStringSet()
        )
    }.getOrDefault(HomeDiscoveryMemory(emptyMap(), emptySet(), emptySet(), emptySet(), emptySet()))

    private fun writeMemory(memory: HomeDiscoveryMemory) {
        val weights = JSONObject()
        memory.playedArtistWeights.forEach { (artist, weight) -> weights.put(artist, weight) }
        val root = JSONObject()
            .put("schema_version", 2)
            .put("played_artist_weights", weights)
            .put("dismissed_tracks", memory.dismissedTrackUrls.toJsonArray())
            .put("dismissed_track_identity_keys", memory.dismissedTrackIdentityKeys.toJsonArray())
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
    value?.trim()?.lowercase()
        ?.takeIf { it.isNotEmpty() && it !in setOf("unknown artist", "various artists", "unknown", "n/a") }
