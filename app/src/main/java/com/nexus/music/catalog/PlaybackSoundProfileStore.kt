package com.nexus.music.catalog

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stores compact acoustic feature vectors produced from the user's active playback.
 * No decoded audio samples or resolved stream URLs are persisted. Repeated observations
 * are folded into a bounded running profile instead of replacing earlier evidence.
 */
internal class PlaybackSoundProfileStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "nexus_playback_sound_profiles_v1",
        Context.MODE_PRIVATE
    )
    private val lock = Any()

    fun put(sourceUrl: String, profile: SoundProfile) = synchronized(lock) {
        if (!CatalogUrlValidator.isValidHttpsUrl(sourceUrl) ||
            profile.origin == FeatureOrigin.METADATA_INFERENCE ||
            profile.embedding.size < 8 ||
            profile.embedding.size > MAX_VECTOR_DIMENSIONS ||
            profile.embedding.any { !it.isFinite() }
        ) return@synchronized

        val root = runCatching {
            JSONObject(preferences.getString(KEY_PROFILES, "{}") ?: "{}")
        }.getOrElse { JSONObject() }

        val existing = root.optJSONObject(sourceUrl)
        val sameModel = existing?.optString("model_version") == profile.modelVersion
        val previousValues = if (sameModel) existing?.optJSONArray("values") else null
        val previous = previousValues?.let { array ->
            if (array.length() != profile.embedding.size) null
            else List(array.length()) { index -> array.optDouble(index, Double.NaN) }
                .takeIf { values -> values.all { it.isFinite() } }
        }
        val previousCount = if (previous != null) {
            existing?.optInt("sample_count", 1)?.coerceIn(1, MAX_OBSERVATIONS) ?: 1
        } else 0
        val accumulated = SoundProfileAccumulator.merge(
            previous = previous,
            previousCount = previousCount,
            incoming = profile.embedding
        ) ?: return@synchronized

        val values = JSONArray()
        accumulated.values.forEach(values::put)
        root.put(sourceUrl, JSONObject()
            .put("model_version", profile.modelVersion)
            .put("origin", profile.origin.name)
            .put("updated_at", System.currentTimeMillis())
            .put("sample_count", accumulated.sampleCount)
            .put("values", values))

        // Bound storage and parsing work. Keep the most recently analysed 300 tracks.
        if (root.length() > MAX_TRACKS) {
            val oldestFirst = root.keys().asSequence().mapNotNull { key ->
                val updated = root.optJSONObject(key)?.optLong("updated_at", 0L) ?: 0L
                key to updated
            }.sortedBy { it.second }.toList()
            oldestFirst.take(root.length() - MAX_TRACKS).forEach { root.remove(it.first) }
        }
        preferences.edit().putString(KEY_PROFILES, root.toString()).apply()
    }

    fun profile(sourceUrl: String): SoundProfile? = synchronized(lock) {
        if (!CatalogUrlValidator.isValidHttpsUrl(sourceUrl)) return@synchronized null
        val record = runCatching {
            JSONObject(preferences.getString(KEY_PROFILES, "{}") ?: "{}")
                .optJSONObject(sourceUrl)
        }.getOrNull() ?: return@synchronized null
        val array = record.optJSONArray("values") ?: return@synchronized null
        if (array.length() < 8 || array.length() > MAX_VECTOR_DIMENSIONS) return@synchronized null
        val values = List(array.length()) { index -> array.optDouble(index, Double.NaN) }
        if (values.any { !it.isFinite() }) return@synchronized null
        val version = record.optString("model_version").takeIf(String::isNotBlank)
            ?: return@synchronized null
        val origin = runCatching {
            FeatureOrigin.valueOf(record.optString("origin"))
        }.getOrNull()?.takeIf { it != FeatureOrigin.METADATA_INFERENCE }
            ?: return@synchronized null
        SoundProfile(embedding = values, origin = origin, modelVersion = version)
    }

    companion object {
        private const val KEY_PROFILES = "profiles"
        private const val MAX_TRACKS = 300
        private const val MAX_VECTOR_DIMENSIONS = 512
        private const val MAX_OBSERVATIONS = 20
    }
}

internal class PlaybackAwareAudioFeatureProvider(
    private val store: PlaybackSoundProfileStore
) : AudioFeatureProvider {
    override fun profile(track: CatalogTrack): SoundProfile =
        store.profile(track.url) ?: MetadataSoundFeatureProvider.profile(track)
}
