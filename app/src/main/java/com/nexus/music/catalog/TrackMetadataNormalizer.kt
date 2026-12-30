package com.nexus.music.catalog

/**
 * Separates the creator/uploader channel from the artist represented by a track.
 * Channel names are not treated as artists unless they carry an explicit YouTube
 * artist marker (Topic/VEVO); a clear "Artist - Title" title is also authoritative.
 */
internal object TrackMetadataNormalizer {
    data class Metadata(val title: String, val artist: String?, val uploader: String?)

    fun normalize(title: String, channelTitle: String?): Metadata {
        val cleanTitle = title.trim().replace(Regex("\\s+"), " ")
        val uploader = channelTitle?.trim()?.takeIf(String::isNotBlank)
        val channelArtist = uploader?.let(::artistFromChannelMarker)
        val titleArtist = artistFromTitle(cleanTitle)
        return Metadata(
            title = cleanTitle,
            artist = titleArtist ?: channelArtist,
            uploader = uploader
        )
    }

    /** Stable key shared by alternate uploads of the same named recording. */
    fun identityKey(title: String, artist: String?, uploader: String? = null): String {
        var normalizedTitle = normalizeText(title)
        val normalizedArtist = normalizeArtistName(artist)
        val normalizedUploader = normalizeArtistName(uploader)
        if (normalizedArtist != null) {
            val prefix = Regex("^" + Regex.escape(normalizedArtist) + "\\s*[-–—:]\\s*", RegexOption.IGNORE_CASE)
            normalizedTitle = normalizedTitle.replace(prefix, "")
        }
        return ((normalizedArtist ?: "uploader:" + normalizedUploader.orEmpty()) + "|" + normalizedTitle).trim('|')
    }

    private fun artistFromChannelMarker(channel: String): String? {
        val topic = Regex("(?i)\\s*[-–—]\\s*topic\\s*$")
        val vevo = Regex("(?i)\\s*vevo\\s*$")
        val value = when {
            topic.containsMatchIn(channel) -> topic.replace(channel, "")
            vevo.containsMatchIn(channel) -> vevo.replace(channel, "")
            else -> return null
        }.trim().trimEnd('-', '–', '—', ' ')
        return normalizeArtistName(value)?.takeIf { it.length >= 2 }
    }

    private fun artistFromTitle(title: String): String? {
        val match = Regex("^(.{2,80}?)\\s+[-–—]\\s+(.{2,120})$").matchEntire(title) ?: return null
        val candidate = match.groupValues[1].trim()
        if (candidate.contains("official", ignoreCase = true) ||
            candidate.equals("lyrics", ignoreCase = true) ||
            candidate.equals("audio", ignoreCase = true)
        ) return null
        return normalizeArtistName(candidate)?.takeIf { it.length >= 2 }
    }

    private fun normalizeText(value: String): String =
        value.lowercase()
            .replace(Regex("\\[[^]]*]"), " ")
            .replace(Regex("\\([^)]*(official|lyrics|audio|video)[^)]*\\)", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
}
