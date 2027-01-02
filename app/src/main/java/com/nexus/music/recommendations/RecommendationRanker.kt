package com.nexus.music.recommendations

import com.nexus.music.catalog.CatalogTrack
import com.nexus.music.catalog.TrackMetadataNormalizer
import com.nexus.music.catalog.normalizeArtistName

internal data class RecommendationSignal(
    val trackUrl: String,
    val title: String,
    val artist: String?,
    val eventType: String,
    val isPositive: Boolean,
    val isNegative: Boolean,
    val replayIndex: Int
)

internal data class RankedForYouTrack(
    val track: CatalogTrack,
    val score: Double,
    val reason: String
)

internal object ForYouResultPolicy {
    /** An empty/expired refresh must never erase a usable cached Home row. */
    fun keepCachedWhenEmpty(cached: List<CatalogTrack>, fresh: List<CatalogTrack>): List<CatalogTrack> =
        fresh.takeIf { it.isNotEmpty() } ?: cached
}

internal object RecommendationRanker {
    fun rank(
        candidates: List<CatalogTrack>,
        signals: List<RecommendationSignal>,
        recentSeedArtists: Set<String>,
        savedSeedArtists: Set<String>,
        heardTrackUrls: Set<String>,
        dismissedTrackUrls: Set<String>,
        blockedArtists: Set<String>,
        dismissedTrackIdentityKeys: Set<String> = emptySet(),
        savedTrackIdentityKeys: Set<String> = emptySet(),
        limit: Int = 20,
        maxPerCreator: Int = 2
    ): List<RankedForYouTrack> {
        if (limit <= 0 || maxPerCreator <= 0) return emptyList()
        val normalizedRecent = recentSeedArtists.mapNotNull(::normalizeArtistName).toSet()
        val normalizedSaved = savedSeedArtists.mapNotNull(::normalizeArtistName).toSet()
        val normalizedBlocked = blockedArtists.mapNotNull(::normalizeArtistName).toSet()
        val artistSignals = signals.groupBy { normalizeArtistName(it.artist) }.filterKeys { it != null }
        val heardIdentityKeys = (signals.asSequence()
            .filter { it.eventType == "PLAYBACK" }
            .map { TrackMetadataNormalizer.identityKey(it.title, it.artist, null, it.trackUrl) } + savedTrackIdentityKeys).toHashSet()
        val scored = candidates.asSequence()
            .filter { it.url.isNotBlank() && it.url !in heardTrackUrls && it.url !in dismissedTrackUrls }
            .filter { track ->
                val identity = TrackMetadataNormalizer.identityKey(track.title, track.artist, track.uploader, track.url)
                identity !in heardIdentityKeys && identity !in dismissedTrackIdentityKeys
            }
            .filter(::isMusicCandidate)
            .distinctBy { TrackMetadataNormalizer.identityKey(it.title, it.artist, it.uploader, it.url) }
            .filterNot { track ->
                normalizeArtistName(track.artist)?.let { it in normalizedBlocked } == true
            }
            .map { track ->
                val artist = normalizeArtistName(track.artist)
                val creator = artist ?: normalizeArtistName(track.uploader) ?: "unknown:${track.url}"
                val events = artistSignals[artist].orEmpty()
                val fullListens = events.count { it.eventType == "PLAYBACK" && it.isPositive && !it.isNegative }
                val replays = events.count { it.eventType == "PLAYBACK" && it.replayIndex > 1 && it.isPositive }
                val saves = events.count { it.eventType == "SAVE" || it.eventType == "PLAYLIST_ADD" }
                val skips = events.count { it.eventType == "PLAYBACK" && it.isNegative }
                val recentSeed = artist != null && artist in normalizedRecent
                val savedSeed = artist != null && artist in normalizedSaved
                val score = fullListens * 5.0 + replays * 3.0 + saves * 4.0 -
                    skips * 5.0 + (if (recentSeed) 3.0 else 0.0) + (if (savedSeed) 4.0 else 0.0)
                val reasons = buildList {
                    if (savedSeed) add("related to a saved artist")
                    if (recentSeed) add("related to a recent listen")
                    if (fullListens > 0) add("${fullListens} full listen(s)")
                    if (replays > 0) add("${replays} qualifying replay(s)")
                    if (saves > 0) add("${saves} save(s)")
                    if (skips > 0) add("${skips} skip(s) reduced the match")
                }
                RankedForYouTrack(track, score, reasons.take(2).joinToString(" · ").ifBlank { "New related discovery" }) to creator
            }
            .sortedByDescending { it.first.score }
            .toList()
        val counts = mutableMapOf<String, Int>()
        return scored.mapNotNull { (ranked, creator) ->
            val count = counts[creator] ?: 0
            if (count >= maxPerCreator) null else {
                counts[creator] = count + 1
                ranked
            }
        }.take(limit)
    }

    private fun isMusicCandidate(track: CatalogTrack): Boolean {
        val duration = track.durationSeconds ?: return false
        if (duration !in 45L..900L || track.title.trim().length < 2) return false
        val title = track.title.lowercase()
        // Match complete, specific phrases only. Generic words such as "review",
        // "reaction", "news", and "how to" can be legitimate song-title text.
        val disallowedPhrases = listOf(
            "full album", "full albums", "album playlist", "continuous mix",
            "reaction video", "karaoke version", "podcast episode", "gameplay video",
            "official trailer", "movie trailer", "music documentary", "song tutorial"
        )
        fun containsWholePhrase(phrase: String): Boolean =
            Regex("(?<![\\\\p{L}\\\\p{N}])" + Regex.escape(phrase) + "(?![\\\\p{L}\\\\p{N}])")
                .containsMatchIn(title)
        return disallowedPhrases.none(::containsWholePhrase) && track.url.startsWith("https://")
    }
}
