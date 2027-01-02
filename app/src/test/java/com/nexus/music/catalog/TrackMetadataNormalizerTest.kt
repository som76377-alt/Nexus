package com.nexus.music.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TrackMetadataNormalizerTest {
    @Test
    fun topicChannelIsConvertedToArtistWithoutKeepingTopicSuffix() {
        val metadata = TrackMetadataNormalizer.normalize("Song title", "Asha Bhosle - Topic")
        assertEquals("Asha Bhosle", metadata.artist)
        assertEquals("Asha Bhosle - Topic", metadata.uploader)
    }

    @Test
    fun vevoChannelIsConvertedToArtist() {
        val metadata = TrackMetadataNormalizer.normalize("Song title", "Artist NameVEVO")
        assertEquals("Artist Name", metadata.artist)
    }

    @Test
    fun artistTitlePrefixSuppliesArtistWhenChannelIsOnlyUploader() {
        val metadata = TrackMetadataNormalizer.normalize("Artist Name - Song title", "Artist Name - Topic")
        assertEquals("Artist Name", metadata.artist)
        assertEquals("Song title", metadata.title)
        assertEquals("Artist Name - Topic", metadata.uploader)
    }

    @Test
    fun ordinaryUploaderIsNotMisrepresentedAsTheArtist() {
        val metadata = TrackMetadataNormalizer.normalize("Song title", "Random Reuploader")
        assertEquals(null, metadata.artist)
        assertEquals("Random Reuploader", metadata.uploader)
    }

    @Test
    fun doesNotGuessArtistFromAlbumHyphenatedTitleWithoutChannelConfirmation() {
        val metadata = TrackMetadataNormalizer.normalize("Tum Hi Ho - Aashiqui 2", "Arijit Singh - Topic")
        assertEquals("Tum Hi Ho - Aashiqui 2", metadata.title)
        assertEquals(null, metadata.artist)
    }

    @Test
    fun splitsSongArtistOrderWhenTopicChannelConfirmsRightSide() {
        val metadata = TrackMetadataNormalizer.normalize(
            "Naat Medley - Huzoor Aa Gayye Hei'n",
            "Huzoor Aa Gayye Hei'n - Topic"
        )
        assertEquals("Naat Medley", metadata.title)
        assertEquals("Huzoor Aa Gayye Hei'n", metadata.artist)
    }

    @Test
    fun splitsArtistSongOrderOnlyWhenVevoChannelConfirmsLeftSide() {
        val metadata = TrackMetadataNormalizer.normalize("Artist Name - Song title", "Artist NameVEVO")
        assertEquals("Song title", metadata.title)
        assertEquals("Artist Name", metadata.artist)
    }

    @Test
    fun keepsOriginalAndSlowedReverbVersionAsSeparateIdentities() {
        val original = TrackMetadataNormalizer.normalize("Song title", "Artist Name - Topic")
        val slowed = TrackMetadataNormalizer.normalize("Song title [Slowed + Reverb]", "Artist Name - Topic")
        assertNotEquals(
            TrackMetadataNormalizer.identityKey(original.title, original.artist, original.uploader),
            TrackMetadataNormalizer.identityKey(slowed.title, slowed.artist, slowed.uploader)
        )
        assertEquals("Song title [Slowed + Reverb]", slowed.title)
    }

    @Test
    fun keepsParenthesizedLiveAndRemixVersionsDistinct() {
        val live = TrackMetadataNormalizer.identityKey("Song title (Live)", "Artist Name")
        val remix = TrackMetadataNormalizer.identityKey("Song title (Remix)", "Artist Name")
        assertNotEquals(live, remix)
    }

    @Test
    fun unknownArtistAndUploaderDoNotCollapseDifferentVideos() {
        assertNotEquals(
            TrackMetadataNormalizer.identityKey("Same title", null, null, "video-a"),
            TrackMetadataNormalizer.identityKey("Same title", null, null, "video-b")
        )
    }

    @Test
    fun alternateUploadsShareIdentityKey() {
        assertEquals(
            TrackMetadataNormalizer.identityKey("Artist Name - Song title", "Artist Name"),
            TrackMetadataNormalizer.identityKey("Song title", "Artist Name")
        )
    }
}
