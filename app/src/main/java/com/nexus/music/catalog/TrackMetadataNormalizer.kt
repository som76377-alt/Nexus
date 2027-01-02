package com.nexus.music.catalog

/**
 * Separates the creator/uploader channel from the artist represented by a track.
 * Channel names are not treated as artists unless they carry an explicit YouTube
 * artist marker (Topic/VEVO/Official). A hyphenated title is split only when
 * one side exactly matches that channel-confirmed artist.
 */
internal object TrackMetadataNormalizer {
    data class Metadata(val title: String, val artist: String?, val uploader: String?)

    fun normalize(title: String, channelTitle: String?): Metadata {
        val cleanTitle = title.trim().replace(Regex("\\s+"), " ")
        val uploader = channelTitle?.trim()?.takeIf(String::isNotBlank)
        val channelArtist = uploader?.let(::artistFromChannelMarker)
        val hasTitleSeparator = Regex("^.{2,120}?\\s+[-–—]\\s+.{2,160}$").matches(cleanTitle)
        val split = channelArtist?.let { confirmedArtist ->
            val sides = Regex("^(.{2,120}?)\\s+[-–—]\\s+(.{2,160})$").matchEntire(cleanTitle)
            sides?.let {
                val left = it.groupValues[1].trim()
                val right = it.groupValues[2].trim()
                when {
                    sameArtist(left, confirmedArtist) -> confirmedArtist to right
                    sameArtist(right, confirmedArtist) -> confirmedArtist to left
                    else -> null
                }
            }
        }
        return Metadata(
            title = split?.second ?: cleanTitle,
            artist = split?.first ?: if (hasTitleSeparator) null else channelArtist,
            uploader = uploader
        )
    }

    /** Stable key shared by alternate uploads of the same named recording. */
    fun identityKey(title: String, artist: String?, uploader: String? = null, fallbackId: String? = null): String {
        val normalizedArtist = normalizeArtistName(artist)
        val normalizedUploader = normalizeArtistName(uploader)
        val titleWithoutArtistPrefix = if (normalizedArtist == null) title else {
            val prefix = Regex("^" + Regex.escape(artist.orEmpty().trim()) + "\\s*[-–—:]\\s*", RegexOption.IGNORE_CASE)
            title.replaceFirst(prefix, "")
        }
        val normalizedTitle = normalizeText(titleWithoutArtistPrefix)
        val ownerKey = normalizedArtist ?: normalizedUploader?.let { "uploader:$it" }
            ?: return "video:" + fallbackId.orEmpty()
        return "$ownerKey|$normalizedTitle"
    }

    private fun artistFromChannelMarker(channel: String): String? {
        val markerPatterns = listOf(
            Regex("(?i)\\s*[-–—]\\s*topic\\s*$"),
            Regex("(?i)\\s*vevo\\s*$"),
            Regex("(?i)\\s*[-–—]?\\s*official(?:\\s+artist\\s+channel)?\\s*$")
        )
        val value = markerPatterns.firstNotNullOfOrNull { marker ->
            if (marker.containsMatchIn(channel)) marker.replace(channel, "").trim()
            else null
        } ?: return null
        return value.takeIf { it.length >= 2 }
    }

    private fun sameArtist(candidate: String, confirmedArtist: String): Boolean =
        normalizeText(candidate) == normalizeText(confirmedArtist)

    private fun normalizeText(value: String): String =
        value.lowercase()
            .replace(Regex("\\([^)]*(official|lyrics|audio|video)[^)]*\\)", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
}
