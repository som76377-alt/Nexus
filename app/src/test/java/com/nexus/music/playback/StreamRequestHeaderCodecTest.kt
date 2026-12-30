package com.nexus.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamRequestHeaderCodecTest {
    @Test
    fun cachedHeadersRoundTripOnlyAllowListedValues() {
        val original = mapOf(
            "User-Agent" to "Nexus/0.1",
            "Referer" to "https://www.youtube.com/",
            "Cookie" to "session=secret",
            "Authorization" to "Bearer secret"
        )

        val restored = StreamRequestHeaderCodec.decode(StreamRequestHeaderCodec.encode(original))

        assertEquals(
            mapOf(
                "User-Agent" to "Nexus/0.1",
                "Referer" to "https://www.youtube.com/"
            ),
            restored
        )
    }

    @Test
    fun malformedCachedHeadersDecodeToEmptyMap() {
        assertTrue(StreamRequestHeaderCodec.decode("not-json").isEmpty())
    }
}
