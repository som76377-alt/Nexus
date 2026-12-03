package com.nexus.music.catalog

import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.IOException

/** Stable provider identity; the configured order is deliberately independent of enum order. */
enum class StreamProvider(val key: String) {
    NEWPIPE("newpipe"),
    PIPED("piped"),
    INVIDIOUS("invidious"),
    YOUTUBE_DATA_API("youtube-data-api");

    companion object {
        val DEFAULT_ORDER = listOf(NEWPIPE, PIPED, INVIDIOUS)

        fun parseOrder(value: String): List<StreamProvider> = runCatching {
            val parsed = value.split(',')
                .map(String::trim)
                .filter(String::isNotEmpty)
                .map { key ->
                    DEFAULT_ORDER.firstOrNull { it.key.equals(key, ignoreCase = true) }
                        ?: throw IllegalArgumentException("Unknown stream provider: $key")
                }
            require(parsed.isNotEmpty()) { "At least one stream provider must be configured." }
            require(parsed.distinct().size == parsed.size) { "Stream provider order contains duplicates." }
            parsed
        }.getOrDefault(DEFAULT_ORDER)
    }
}

enum class StreamErrorClass {
    TRANSIENT, RATE_LIMITED, ACCESS_BLOCKED, INVALID_SOURCE, UNSUPPORTED, CONTENT_UNAVAILABLE, NETWORK, UNKNOWN
}

/** Health is isolated by operation so search load cannot suppress playback resolution. */
enum class ProviderOperation(val key: String) {
    SEARCH("search"),
    RESOLVE("resolve")
}

/** A provider cannot faithfully perform a requested operation or filter. */
class ProviderCapabilityException(message: String) : IOException(message)

/** The provider returned malformed data or a response that violates its API contract. */
class ProviderResponseException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The requested item has no usable content; this does not imply provider-wide failure. */
class ProviderContentException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** HTTP failure from the resolved media URL during the provider-attributed stream probe. */
class ProviderStreamProbeException(val statusCode: Int) :
    IOException("The resolved stream is not reachable (HTTP $statusCode).")

/** HTTP response failure retaining status so provider health uses the correct cooldown class. */
class ProviderHttpException(
    val statusCode: Int,
    provider: String,
    val retryAfterMs: Long? = null
) : IOException("$provider API returned HTTP $statusCode.")

object StreamErrorClassifier {
    fun classify(error: Throwable): StreamErrorClass = when (error) {
        is ContentNotAvailableException, is ProviderContentException -> StreamErrorClass.CONTENT_UNAVAILABLE
        is ReCaptchaException -> StreamErrorClass.RATE_LIMITED
        is ProviderCapabilityException -> StreamErrorClass.UNSUPPORTED
        is ProviderResponseException -> StreamErrorClass.UNKNOWN
        is ProviderStreamProbeException -> when (error.statusCode) {
            429 -> StreamErrorClass.RATE_LIMITED
            401, 403 -> StreamErrorClass.ACCESS_BLOCKED
            400, 404, 410, 422 -> StreamErrorClass.UNSUPPORTED
            else -> StreamErrorClass.TRANSIENT
        }
        is ProviderHttpException -> when (error.statusCode) {
            429 -> StreamErrorClass.RATE_LIMITED
            401, 403 -> StreamErrorClass.ACCESS_BLOCKED
            400, 404, 405, 410, 422, 501 -> StreamErrorClass.UNSUPPORTED
            else -> StreamErrorClass.TRANSIENT
        }
        is SignInConfirmNotBotException -> StreamErrorClass.ACCESS_BLOCKED
        is IllegalArgumentException -> StreamErrorClass.INVALID_SOURCE
        is IOException -> StreamErrorClass.NETWORK
        else -> StreamErrorClass.UNKNOWN
    }
}
