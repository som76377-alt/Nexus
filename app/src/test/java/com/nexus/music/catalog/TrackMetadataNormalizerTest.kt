package com.nexus.music.catalog

import org.junit.Assert.assertEquals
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
        val metadata = TrackMetadataNormalizer.normalize("Artist Name - Song title", "Music Label")
        assertEquals("Artist Name", metadata.artist)
        assertEquals("Music Label", metadata.uploader)
    }

    @Test
    fun ordinaryUploaderIsNotMisrepresentedAsTheArtist() {
        val metadata = TrackMetadataNormalizer.normalize("Song title", "Random Reuploader")
        assertEquals(null, metadata.artist)
        assertEquals("Random Reuploader", metadata.uploader)
    }

    @Test
    fun alternateUploadsShareIdentityKey() {
        assertEquals(
            TrackMetadataNormalizer.identityKey("Artist Name - Song title", "Artist Name"),
            TrackMetadataNormalizer.identityKey("Song title", "Artist Name")
        )
    }
}
