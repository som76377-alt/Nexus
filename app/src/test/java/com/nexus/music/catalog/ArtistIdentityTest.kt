package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistIdentityTest {
    @Test fun topicChannelIsArtistButUploaderRemainsAvailableSeparately() {
        val metadata = ArtistIdentityResolver.resolve("Song title", "A R Rahman - Topic")
        assertEquals("A R Rahman", metadata.artist)
        assertEquals("A R Rahman - Topic", metadata.uploaderName)
        assertEquals("Song title", metadata.title)
    }

    @Test fun vevoSuffixIsRemovedFromArtistCredit() {
        val metadata = ArtistIdentityResolver.resolve("Song title", "TaylorSwiftVEVO")
        assertEquals("TaylorSwift", metadata.artist)
        assertEquals("TaylorSwiftVEVO", metadata.uploaderName)
    }

    @Test fun ordinaryLabelOrUploaderIsNotMistakenForArtist() {
        val metadata = ArtistIdentityResolver.resolve("Song title", "T-Series")
        assertNull(metadata.artist)
        assertEquals("T-Series", metadata.uploaderName)
    }

    @Test fun artistDashTitleSeparatesCreditAndSongTitle() {
        val metadata = ArtistIdentityResolver.resolve("A R Rahman - Kun Faya Kun (Official Video)", "T-Series")
        assertEquals("A R Rahman", metadata.artist)
        assertEquals("Kun Faya Kun (Official Video)", metadata.title)
        assertEquals("T-Series", metadata.uploaderName)
    }

    @Test fun duplicateUploadsMergeButDifferentArtistsAndVersionsRemainDistinct() {
        val first = track("abcdefghijk", "Song Name", "Artist", 200L)
        val duplicate = track("lmnopqrstuv", "Song Name", null, 204L).copy(
            uploaderName = "Label",
            thumbnailUrl = "https://img.example/cover.jpg",
            viewCount = 900L
        )
        val differentArtist = track("zyxwvutsrqp", "Song Name", "Another Artist", 200L)
        val differentVersion = track("abcdefghij2", "Song Name", "Artist", 245L)
        val merged = CatalogTrackDeduplicator.merge(listOf(first, duplicate, differentArtist, differentVersion))
        assertEquals(3, merged.size)
        assertEquals("Artist", merged.first().artist)
        assertEquals(900L, merged.first().viewCount)
        assertTrue(merged.first().thumbnailUrl != null)
    }

    private fun track(id: String, title: String, artist: String?, duration: Long) = CatalogTrack(
        url = "https://www.youtube.com/watch?v=$id",
        title = title,
        artist = artist,
        thumbnailUrl = null,
        durationSeconds = duration,
        viewCount = null
    )
}
