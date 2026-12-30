package com.nexus.music.catalog

import java.util.Locale

/** Channel identity is never silently treated as artist credit. */
internal object ArtistIdentityResolver {
    data class Metadata(val title: String, val artist: String?, val uploaderName: String?)

    fun resolve(title: String?, uploaderName: String?): Metadata {
        val rawTitle = title.orEmpty().trim()
        val uploader = uploaderName?.trim()?.takeIf(String::isNotBlank)
        val titleCredit = ARTIST_TITLE.matchEntire(rawTitle)
            ?.let { it.groupValues[1].trim() to it.groupValues[2].trim() }
            ?.takeIf { (artist, song) ->
                artist.length in 2..80 && song.isNotBlank() &&
                    artist.lowercase(Locale.ROOT) !in GENERIC_CREDITS
            }
        val topic = uploader?.endsWith(" - Topic", ignoreCase = true) == true
        val vevo = uploader?.endsWith("VEVO", ignoreCase = true) == true
        val channelCredit = when {
            topic -> uploader!!.dropLast(" - Topic".length).trim()
            vevo -> uploader!!.dropLast("VEVO".length).trim().trimEnd('-', '_', ' ')
            else -> null
        }?.takeIf(String::isNotBlank)
        return Metadata(
            title = titleCredit?.second ?: rawTitle,
            artist = titleCredit?.first ?: channelCredit,
            uploaderName = uploader
        )
    }

    private val ARTIST_TITLE = Regex("^(.{2,80}?)\\s+-\\s+(.+)$")
    private val GENERIC_CREDITS = setOf("official", "lyrics", "music", "audio", "topic")
}

/** Collapses alternate uploads of the same recording, but preserves distinct artists/versions. */
internal object CatalogTrackDeduplicator {
    fun isDuplicate(first: CatalogTrack, second: CatalogTrack): Boolean = sameRecording(first, second)

    /** Stores stable song keys so alternate uploads stay dismissed. */
    fun dismissalKeys(track: CatalogTrack): Set<String> {
        val title = normalizedTitle(track.title)
        if (title.isBlank()) return emptySet()
        val artist = normalizeArtistName(track.artist)
        return buildSet {
            add("song:" + title)
            if (artist != null) add("artist:" + artist + ":" + title)
        }
    }

    fun isDismissed(track: CatalogTrack, dismissed: Set<String>): Boolean {
        if (track.url in dismissed) return true
        val title = normalizedTitle(track.title)
        val artist = normalizeArtistName(track.artist)
        return if (artist != null) ("artist:" + artist + ":" + title) in dismissed
        else ("song:" + title) in dismissed
    }

    fun merge(tracks: List<CatalogTrack>): List<CatalogTrack> {
        val result = mutableListOf<CatalogTrack>()
        tracks.forEach { candidate ->
            val index = result.indexOfFirst { sameRecording(it, candidate) }
            if (index < 0) result += candidate else result[index] = richer(result[index], candidate)
        }
        return result
    }

    private fun sameRecording(first: CatalogTrack, second: CatalogTrack): Boolean {
        val firstTitle = normalizedTitle(first.title)
        if (firstTitle.isBlank() || firstTitle != normalizedTitle(second.title)) return false
        val firstArtist = normalizeArtistName(first.artist)
        val secondArtist = normalizeArtistName(second.artist)
        if (firstArtist != null && secondArtist != null && firstArtist != secondArtist) return false
        if (firstArtist == null && secondArtist == null) {
            val firstUploader = first.uploaderName?.trim()?.lowercase(Locale.ROOT)
            val secondUploader = second.uploaderName?.trim()?.lowercase(Locale.ROOT)
            if (firstUploader != null && secondUploader != null && firstUploader != secondUploader) return false
        }
        val firstDuration = first.durationSeconds
        val secondDuration = second.durationSeconds
        return firstDuration == null || secondDuration == null ||
            kotlin.math.abs(firstDuration - secondDuration) <= DURATION_TOLERANCE_SECONDS
    }

    private fun richer(first: CatalogTrack, second: CatalogTrack): CatalogTrack {
        val preferred = if (quality(second) > quality(first)) second else first
        return preferred.copy(
            artist = first.artist ?: second.artist,
            uploaderName = first.uploaderName ?: second.uploaderName,
            thumbnailUrl = preferred.thumbnailUrl ?: first.thumbnailUrl ?: second.thumbnailUrl,
            durationSeconds = preferred.durationSeconds ?: first.durationSeconds ?: second.durationSeconds,
            viewCount = listOfNotNull(first.viewCount, second.viewCount).maxOrNull()
        )
    }

    private fun quality(track: CatalogTrack): Int =
        (if (track.artist != null) 8 else 0) +
            (if (track.thumbnailUrl != null) 2 else 0) +
            (if (track.durationSeconds != null) 1 else 0) +
            (if (track.viewCount != null) 1 else 0)

    private fun normalizedTitle(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("\\b(official audio|official video|lyrics video|lyric video)\\b"), " ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    private const val DURATION_TOLERANCE_SECONDS = 6L
}
