package com.nexus.music.recommendations

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import com.nexus.music.catalog.CatalogTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@Entity(
    tableName = "listening_events",
    indices = [
        Index(value = ["trackUrl", "eventType", "occurredAtMs"]),
        Index(value = ["occurredAtMs"])
    ]
)
internal data class ListeningEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackUrl: String,
    val title: String,
    val artist: String?,
    val thumbnailUrl: String?,
    val durationMs: Long,
    val listenedMs: Long,
    val occurredAtMs: Long,
    val source: String,
    val eventType: String,
    val isPositive: Boolean,
    val isNegative: Boolean,
    val replayIndex: Int
)

@Dao
internal abstract class ListeningEventDao {
    @Insert
    abstract suspend fun insert(event: ListeningEventEntity): Long

    @Query(
        "SELECT COUNT(*) FROM listening_events " +
            "WHERE trackUrl = :trackUrl AND eventType = 'PLAYBACK'"
    )
    abstract suspend fun playbackCount(trackUrl: String): Int

    @Query(
        "SELECT isNegative FROM listening_events " +
            "WHERE trackUrl = :trackUrl AND eventType = 'PLAYBACK' " +
            "ORDER BY occurredAtMs DESC, id DESC LIMIT 1"
    )
    abstract suspend fun immediatelyPreviousPlaybackWasSkip(trackUrl: String): Boolean?

    /** Replay classification and insertion are atomic, including across process restarts. */
    @Transaction
    open suspend fun insertPlaybackSession(event: ListeningEventEntity): Long {
        val previousPlaybackCount = playbackCount(event.trackUrl)
        val previousPlayWasSkip = immediatelyPreviousPlaybackWasSkip(event.trackUrl) == true
        val replayIndex = previousPlaybackCount + 1
        val meaningfullyHeard = event.listenedMs >= 30_000L ||
            (event.durationMs > 0L &&
                event.listenedMs.toDouble() / event.durationMs >= 0.80)
        val qualifyingReplay = replayIndex > 1 &&
            !previousPlayWasSkip &&
            !event.isNegative &&
            meaningfullyHeard
        return insert(
            event.copy(
                replayIndex = replayIndex,
                isPositive = event.isPositive || qualifyingReplay
            )
        )
    }

    @Query("SELECT * FROM listening_events ORDER BY occurredAtMs DESC LIMIT :limit")
    abstract suspend fun recentEvents(limit: Int = 1000): List<ListeningEventEntity>
}

@Database(
    entities = [ListeningEventEntity::class],
    version = 1,
    exportSchema = false
)
internal abstract class ListeningSignalDatabase : RoomDatabase() {
    abstract fun listeningEvents(): ListeningEventDao

    companion object {
        @Volatile
        private var instance: ListeningSignalDatabase? = null

        fun get(context: Context): ListeningSignalDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ListeningSignalDatabase::class.java,
                    "nexus_listening_signals.db"
                ).build().also { instance = it }
            }
    }
}

internal object ListeningSignalReader {
    suspend fun recent(context: Context, limit: Int = 1200): List<RecommendationSignal> =
        ListeningSignalDatabase.get(context).listeningEvents().recentEvents(limit).map { event ->
            RecommendationSignal(
                trackUrl = event.trackUrl,
                title = event.title,
                artist = event.artist,
                eventType = event.eventType,
                isPositive = event.isPositive,
                isNegative = event.isNegative,
                replayIndex = event.replayIndex
            )
        }
}

/** Non-blocking writer shared by the playback service and explicit save/playlist actions. */
internal object ListeningEventWriter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun recordPlayback(context: Context, session: ListeningSessionSummary) {
        scope.launch {
            ListeningSignalDatabase.get(context).listeningEvents().insertPlaybackSession(
                ListeningEventEntity(
                    trackUrl = session.track.url,
                    title = session.track.title,
                    artist = session.track.artist,
                    thumbnailUrl = session.track.thumbnailUrl,
                    durationMs = session.durationMs,
                    listenedMs = session.listenedMs,
                    occurredAtMs = session.startedAtMs,
                    source = session.source,
                    eventType = "PLAYBACK",
                    isPositive = session.isFullListen,
                    isNegative = session.skipped,
                    replayIndex = session.replayIndex
                )
            )
        }
    }

    fun recordStrongPositive(
        context: Context,
        track: CatalogTrack,
        eventType: String,
        source: String
    ) {
        scope.launch {
            ListeningSignalDatabase.get(context).listeningEvents().insert(
                ListeningEventEntity(
                    trackUrl = track.url,
                    title = track.title,
                    artist = track.artist,
                    thumbnailUrl = track.thumbnailUrl,
                    durationMs = (track.durationSeconds ?: 0L) * 1_000L,
                    listenedMs = 0L,
                    occurredAtMs = System.currentTimeMillis(),
                    source = source,
                    eventType = eventType,
                    isPositive = true,
                    isNegative = false,
                    replayIndex = 0
                )
            )
        }
    }
}
