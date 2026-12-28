package com.nexus.music.recommendations

import com.nexus.music.catalog.CatalogTrack
import org.json.JSONArray
import org.json.JSONObject

/**
 * One completed listening session. We intentionally record sessions rather than only
 * the latest play timestamp, so repeats, completion and quick skips remain distinguishable.
 */
internal data class ListeningSignal(
    val track: CatalogTrack,
    val playedAtMs: Long,
    val listenedMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    val skipped: Boolean,
    val replayIndex: Int
) {
    val listenRatio: Double
        get() = if (durationMs > 0L) (listenedMs.toDouble() / durationMs).coerceIn(0.0, 1.0) else 0.0
}

/** Pure playback-state accumulator; it never treats a tap or a buffering event as a listen. */
internal class PlaybackListeningTracker {
    private data class ActiveSession(
        val track: CatalogTrack,
        val startedAtMs: Long,
        var listenedMs: Long,
        var lastPositionMs: Long,
        var lastElapsedMs: Long
    )

    private var active: ActiveSession? = null
    private val sessionCounts = mutableMapOf<String, Int>()

    fun onSnapshot(
        sourceId: String,
        title: String,
        artist: String,
        artworkUrl: String?,
        positionMs: Long,
        durationMs: Long,
        playbackState: Int,
        playWhenReady: Boolean,
        elapsedRealtimeMs: Long,
        wallClockMs: Long
    ): ListeningSignal? {
        var finished: ListeningSignal? = null
        val current = active
        val hasTrack = sourceId.isNotBlank() && title.isNotBlank()
        val sameTrack = current?.track?.url == sourceId

        if (current != null && (!hasTrack || !sameTrack || playbackState == STATE_ENDED)) {
            finished = finish(current, completed = playbackState == STATE_ENDED, wallClockMs, classifySkip = hasTrack && !sameTrack)
            active = null
        }

        if (!hasTrack || playbackState == STATE_IDLE || playbackState == STATE_ENDED) return finished

        var session = active
        if (session == null && playbackState == STATE_READY && playWhenReady) {
            val track = CatalogTrack(
                url = sourceId,
                title = title,
                artist = artist.takeIf(String::isNotBlank),
                thumbnailUrl = artworkUrl,
                durationSeconds = durationMs.takeIf { it > 0L }?.div(1_000L),
                viewCount = null
            )
            session = ActiveSession(
                track = track,
                startedAtMs = wallClockMs,
                listenedMs = 0L,
                lastPositionMs = positionMs.coerceAtLeast(0L),
                lastElapsedMs = elapsedRealtimeMs
            )
            active = session
        }

        if (session != null && playWhenReady && playbackState == STATE_READY) {
            val positionDelta = positionMs - session.lastPositionMs
            val elapsedDelta = (elapsedRealtimeMs - session.lastElapsedMs).coerceAtLeast(0L)
            // Ignore seeks and stale snapshots. Normal UI polling is 500 ms.
            val plausibleMax = (elapsedDelta + 1_500L).coerceAtLeast(2_000L).coerceAtMost(5_000L)
            if (positionDelta in 1L..plausibleMax) {
                session.listenedMs += positionDelta
            }
        }
        session?.lastPositionMs = positionMs.coerceAtLeast(0L)
        session?.lastElapsedMs = elapsedRealtimeMs
        return finished
    }

    fun flush(wallClockMs: Long): ListeningSignal? {
        val current = active ?: return null
        active = null
        return finish(current, completed = false, wallClockMs, classifySkip = false)
    }

    private fun finish(session: ActiveSession, completed: Boolean, wallClockMs: Long, classifySkip: Boolean): ListeningSignal {
        val durationMs = (session.track.durationSeconds ?: 0L) * 1_000L
        val ratio = if (durationMs > 0L) session.listenedMs.toDouble() / durationMs else 0.0
        val skipped = classifySkip && !completed && session.listenedMs < 30_000L && ratio < 0.25
        val replayIndex = (sessionCounts[session.track.url] ?: 0) + 1
        sessionCounts[session.track.url] = replayIndex
        return ListeningSignal(
            track = session.track,
            playedAtMs = session.startedAtMs.takeIf { it > 0L } ?: wallClockMs,
            listenedMs = session.listenedMs.coerceAtLeast(0L),
            durationMs = durationMs,
            completed = completed,
            skipped = skipped,
            replayIndex = replayIndex
        )
    }

    private companion object {
        const val STATE_IDLE = 1
        const val STATE_READY = 3
        const val STATE_ENDED = 4
    }
}

/** Bounded on-device event log. No resolved stream URLs or external account data are stored. */
internal class ListeningSignalStore(context: android.content.Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "nexus_listening_signals_v1",
        android.content.Context.MODE_PRIVATE
    )
    private val lock = Any()

    fun snapshot(): List<ListeningSignal> = synchronized(lock) { readSignals() }

    fun record(signal: ListeningSignal) = synchronized(lock) {
        val next = (readSignals() + signal).takeLast(MAX_EVENTS)
        writeSignals(next)
    }

    fun recordSaved(track: CatalogTrack, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val next = (readSignals() + ListeningSignal(track, nowMs, 0L, 0L, false, false, 0))
            .takeLast(MAX_EVENTS)
        writeSignals(next)
        preferences.edit().putString(LAST_ACTION_KEY, "saved").putString(LAST_ACTION_TRACK_KEY, track.url).apply()
    }

    fun recordDismissed(track: CatalogTrack) = synchronized(lock) {
        preferences.edit().putString(LAST_ACTION_KEY, "dismissed").putString(LAST_ACTION_TRACK_KEY, track.url).apply()
    }

    private fun readSignals(): List<ListeningSignal> {
        val raw = preferences.getString(EVENTS_KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val url = item.optString("url")
                    if (!url.startsWith("https://")) continue
                    val title = item.optString("title")
                    if (title.isBlank()) continue
                    add(
                        ListeningSignal(
                            track = CatalogTrack(
                                url = url,
                                title = title,
                                artist = item.optString("artist").takeIf(String::isNotBlank),
                                thumbnailUrl = item.optString("thumbnail").takeIf { it.startsWith("https://") },
                                durationSeconds = item.optLong("duration_seconds", -1L).takeIf { it >= 0L },
                                viewCount = null
                            ),
                            playedAtMs = item.optLong("played_at", 0L),
                            listenedMs = item.optLong("listened_ms", 0L).coerceAtLeast(0L),
                            durationMs = item.optLong("duration_ms", 0L).coerceAtLeast(0L),
                            completed = item.optBoolean("completed", false),
                            skipped = item.optBoolean("skipped", false),
                            replayIndex = item.optInt("replay_index", 1).coerceAtLeast(1)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeSignals(signals: List<ListeningSignal>) {
        val array = JSONArray()
        signals.forEach { signal ->
            array.put(
                JSONObject()
                    .put("url", signal.track.url)
                    .put("title", signal.track.title)
                    .put("artist", signal.track.artist ?: "")
                    .put("thumbnail", signal.track.thumbnailUrl ?: "")
                    .put("duration_seconds", signal.track.durationSeconds ?: -1L)
                    .put("played_at", signal.playedAtMs)
                    .put("listened_ms", signal.listenedMs)
                    .put("duration_ms", signal.durationMs)
                    .put("completed", signal.completed)
                    .put("skipped", signal.skipped)
                    .put("replay_index", signal.replayIndex)
            )
        }
        preferences.edit().putString(EVENTS_KEY, array.toString()).apply()
    }

    private companion object {
        const val EVENTS_KEY = "events_v1"
        const val LAST_ACTION_KEY = "last_explicit_action"
        const val LAST_ACTION_TRACK_KEY = "last_explicit_action_track"
        const val MAX_EVENTS = 1_000
    }
}
