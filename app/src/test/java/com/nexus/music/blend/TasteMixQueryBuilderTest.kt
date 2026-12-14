package com.nexus.music.blend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TasteMixQueryBuilderTest {
    @Test
    fun usesHighestRankedArtistsAndLimitsTheSearchSeed() {
        val profile = TasteProfile(
            generatedAtMs = 100L,
            artists = listOf(
                ArtistTaste("Artist A", 4.0),
                ArtistTaste("Artist B", 3.0),
                ArtistTaste("Artist C", 2.0),
                ArtistTaste("Artist D", 1.0),
                ArtistTaste("Artist E", 0.5)
            )
        )

        assertEquals(
            "songs similar to Artist A, Artist B, Artist C",
            TasteMixQueryBuilder.build(profile, limit = 3)
        )
    }

    @Test
    fun usesFallbackArtistsAndRemovesDuplicatesIgnoringCase() {
        val profile = TasteProfile(
            generatedAtMs = 100L,
            artists = listOf(ArtistTaste("Arijit Singh", 1.0))
        )

        assertEquals(
            "songs similar to Arijit Singh, Shreya Ghoshal",
            TasteMixQueryBuilder.build(
                profile,
                fallbackArtists = listOf("arijit singh", "Shreya Ghoshal")
            )
        )
    }

    @Test
    fun emptyTasteProducesNoQuery() {
        assertNull(TasteMixQueryBuilder.build(TasteProfile(100L, emptyList())))
    }
}
