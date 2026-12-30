package com.nexus.music.playback

import com.nexus.music.catalog.sanitizeStreamRequestHeaders
import org.json.JSONObject

/** Stores only the allow-listed, non-secret stream request headers alongside cached URLs. */
internal object StreamRequestHeaderCodec {
    fun encode(headers: Map<String, String>): String =
        JSONObject(sanitizeStreamRequestHeaders(headers)).toString()

    fun decode(encoded: String): Map<String, String> = runCatching {
        val json = JSONObject(encoded)
        val values = buildMap {
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = json.optString(key).takeIf(String::isNotBlank) ?: continue
                put(key, value)
            }
        }
        sanitizeStreamRequestHeaders(values)
    }.getOrDefault(emptyMap())
}
