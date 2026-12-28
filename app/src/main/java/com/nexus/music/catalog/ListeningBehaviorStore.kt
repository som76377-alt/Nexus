package com.nexus.music.catalog

import android.content.Context
import com.nexus.music.playback.PlaybackSnapshot
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * Local listening-behaviour ledger. It stores canonical catalogue URLs and aggregate
 * listening signals only; temporary resolved stream URLs are never persisted.
 *
 * Progress is sampled from Media3 snapshots. Small backwards/forwards jumps (seeks,
 * buffering and state restoration) are not counted as listening time.
 */
internal data class ListeningBehavior(
    val track: CatalogTrack,
    val listenedMs: Long,
    val durationMs: Long,
    val playStarts: Int,
    val completions: Int,
    val skips: Int,
    val lastPlayedAtMs: Long
) {
    val completionRatio: Double
        get() = if (durationMs > 0L && playStarts > 0) {
            (listenedMs.toDouble() / (durationMs * playStarts.toDouble())).coerceIn(0.0, 1.0)
        } else 0.0
}

internal object ListeningBehaviorPolicy {
    fun shouldStartSession(playbackState: Int): Boolean =
        playbackState != androidx.media3.common.Player.STATE_IDLE &&
            playbackState != androidx.media3.common.Player.STATE_ENDED
}

internal class ListeningBehaviorStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nexus_listening_behavior_v1", Context.MODE_PRIVATE)
    private val lock = Any()
    private var activeUrl: String? = null
    private var activeTrack: CatalogTrack? = null
    private var lastPositionMs = 0L
    private var sessionListenedMs = 0L
    private var sessionPersistedMs = 0L
    private var lastPersistAtMs = 0L

    fun observe(snapshot: PlaybackSnapshot, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val url = snapshot.sourceId.takeIf(CatalogUrlValidator::isValidHttpsUrl)
        if (url != activeUrl) {
            finishActive(completed = false, nowMs = nowMs)
            // Selecting/clearing a media item can publish STATE_IDLE. Do not count that
            // as a listening start; wait until Media3 has entered buffering or ready state.
            val canStartSession = ListeningBehaviorPolicy.shouldStartSession(snapshot.playbackState)
            activeUrl = url.takeIf { canStartSession }
            activeTrack = if (url != null && canStartSession) CatalogTrack(
                url = url,
                title = snapshot.title,
                artist = snapshot.artist.takeIf(String::isNotBlank),
                thumbnailUrl = snapshot.artworkUrl,
                durationSeconds = snapshot.durationMs.takeIf { it > 0L }?.div(1_000L),
                viewCount = null
            ) else null
            lastPositionMs = snapshot.positionMs.coerceAtLeast(0L)
            sessionListenedMs = 0L
            sessionPersistedMs = 0L
            lastPersistAtMs = nowMs
            if (activeUrl != null) mutate(activeUrl!!) { old ->
                old.copy(track = activeTrack ?: old.track, playStarts = old.playStarts + 1, lastPlayedAtMs = nowMs)
            }
        }

        val existingTrack = activeTrack ?: return@synchronized
        val track = existingTrack.copy(
            title = snapshot.title.ifBlank { existingTrack.title },
            artist = snapshot.artist.takeIf(String::isNotBlank) ?: existingTrack.artist,
            thumbnailUrl = snapshot.artworkUrl ?: existingTrack.thumbnailUrl,
            durationSeconds = snapshot.durationMs.takeIf { it > 0L }?.div(1_000L) ?: existingTrack.durationSeconds
        )
        activeTrack = track
        if (snapshot.isPlaying && snapshot.sourceId == track.url) {
            val position = snapshot.positionMs.coerceAtLeast(0L)
            val delta = position - lastPositionMs
            if (delta in 1L..2_500L) sessionListenedMs += delta
            lastPositionMs = position
            if (snapshot.durationMs > 0L && nowMs - lastPersistAtMs >= PERSIST_INTERVAL_MS) {
                persistProgress(track, sessionListenedMs, snapshot.durationMs, nowMs)
                lastPersistAtMs = nowMs
            }
        } else {
            lastPositionMs = snapshot.positionMs.coerceAtLeast(0L)
        }

        if (snapshot.playbackState == androidx.media3.common.Player.STATE_ENDED) {
            val duration = max(snapshot.durationMs, 0L)
            persistProgress(track, sessionListenedMs, duration, nowMs)
            finishActive(completed = duration > 0L && sessionListenedMs.toDouble() / duration >= COMPLETION_RATIO, nowMs = nowMs)
        }
    }

    fun snapshot(): List<ListeningBehavior> = synchronized(lock) {
        readAll().values.sortedByDescending { it.lastPlayedAtMs }
    }

    private fun persistProgress(track: CatalogTrack, sessionMs: Long, durationMs: Long, nowMs: Long) {
        if (sessionMs <= 0L) return
        val deltaToPersist = (sessionMs - sessionPersistedMs).coerceAtLeast(0L)
        if (deltaToPersist == 0L && durationMs <= 0L) return
        sessionPersistedMs = max(sessionPersistedMs, sessionMs)
        mutate(track.url) { old ->
            old.copy(
                track = track.copy(durationSeconds = durationMs.takeIf { it > 0L }?.div(1_000L) ?: track.durationSeconds),
                listenedMs = old.listenedMs + deltaToPersist,
                durationMs = max(old.durationMs, durationMs),
                lastPlayedAtMs = nowMs
            )
        }
    }

    private fun finishActive(completed: Boolean, nowMs: Long) {
        val track = activeTrack ?: return
        if (sessionListenedMs > 0L) {
            val knownDuration = (track.durationSeconds ?: 0L) * 1_000L
            persistProgress(track, sessionListenedMs, knownDuration, nowMs)
            mutate(track.url) { old ->
                old.copy(
                    completions = old.completions + if (completed) 1 else 0,
                    skips = old.skips + if (!completed && old.durationMs > 0L &&
                        sessionListenedMs.toDouble() / old.durationMs < SKIP_RATIO
                    ) 1 else 0,
                    lastPlayedAtMs = nowMs
                )
            }
        }
        activeUrl = null
        activeTrack = null
        lastPositionMs = 0L
        sessionListenedMs = 0L
        sessionPersistedMs = 0L
    }

    private fun mutate(url: String, transform: (ListeningBehavior) -> ListeningBehavior) {
        val all = readAll().toMutableMap()
        val existing = all[url] ?: ListeningBehavior(
            track = activeTrack ?: CatalogTrack(url, "", null, null, null, null),
            listenedMs = 0L, durationMs = 0L, playStarts = 0,
            completions = 0, skips = 0, lastPlayedAtMs = 0L
        )
        all[url] = transform(existing)
        val json = JSONArray()
        all.values.sortedByDescending { it.lastPlayedAtMs }.take(MAX_TRACKS).forEach { item ->
            json.put(JSONObject()
                .put("url", item.track.url)
                .put("title", item.track.title)
                .put("artist", item.track.artist ?: "")
                .put("thumbnail", item.track.thumbnailUrl ?: "")
                .put("duration", item.track.durationSeconds ?: -1L)
                .put("listened_ms", item.listenedMs)
                .put("duration_ms", item.durationMs)
                .put("starts", item.playStarts)
                .put("completions", item.completions)
                .put("skips", item.skips)
                .put("last_played", item.lastPlayedAtMs))
        }
        prefs.edit().putString(KEY, json.toString()).apply()
    }

    private fun readAll(): Map<String, ListeningBehavior> = runCatching {
        val array = JSONArray(prefs.getString(KEY, "[]") ?: "[]")
        buildMap {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val url = item.optString("url")
                if (!CatalogUrlValidator.isValidHttpsUrl(url)) continue
                val track = CatalogTrack(
                    url = url,
                    title = item.optString("title"),
                    artist = item.optString("artist").takeIf(String::isNotBlank),
                    thumbnailUrl = item.optString("thumbnail").takeIf(CatalogUrlValidator::isValidHttpsUrl),
                    durationSeconds = item.optLong("duration", -1L).takeIf { it >= 0L },
                    viewCount = null
                )
                put(url, ListeningBehavior(
                    track = track,
                    listenedMs = item.optLong("listened_ms", 0L).coerceAtLeast(0L),
                    durationMs = item.optLong("duration_ms", 0L).coerceAtLeast(0L),
                    playStarts = item.optInt("starts", 0).coerceAtLeast(0),
                    completions = item.optInt("completions", 0).coerceAtLeast(0),
                    skips = item.optInt("skips", 0).coerceAtLeast(0),
                    lastPlayedAtMs = item.optLong("last_played", 0L).coerceAtLeast(0L)
                ))
            }
        }
    }.getOrDefault(emptyMap())

    private companion object {
        const val KEY = "events_v1"
        const val MAX_TRACKS = 500
        const val PERSIST_INTERVAL_MS = 15_000L
        const val COMPLETION_RATIO = 0.85
        const val SKIP_RATIO = 0.25
    }
}
