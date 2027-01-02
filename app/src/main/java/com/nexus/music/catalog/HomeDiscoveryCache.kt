package com.nexus.music.catalog

import android.content.Context
import android.util.Base64

internal data class HomeShelfSpec(
    val id: String,
    val title: String,
    val query: String,
    val scope: YoutubeSearchScope = YoutubeSearchScope.MUSIC_SONGS
)

internal data class HomeShelfSnapshot(
    val fetchedAtEpochMs: Long,
    val pool: List<CatalogTrack>,
    val displayedTracks: List<CatalogTrack>,
    /** URLs ordered oldest-shown first and newest-shown last. */
    val history: List<String>
)

internal class HomeDiscoveryCacheStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "home_discovery_cache_v1",
        Context.MODE_PRIVATE
    )

    fun read(shelfId: String): HomeShelfSnapshot? =
        preferences.getString(shelfId, null)?.let(HomeDiscoveryCacheCodec::decode)

    fun write(shelfId: String, snapshot: HomeShelfSnapshot) {
        preferences.edit().putString(shelfId, HomeDiscoveryCacheCodec.encode(snapshot)).apply()
    }

    fun readPlan(): List<HomeShelfSpec> =
        preferences.getString(PLAN_KEY, null)?.let(HomeDiscoveryPlanCodec::decode).orEmpty()

    fun writePlan(plan: List<HomeShelfSpec>) {
        preferences.edit().putString(PLAN_KEY, HomeDiscoveryPlanCodec.encode(plan)).apply()
    }

    private companion object {
        const val PLAN_KEY = "__home_shelf_plan_v1"
    }
}

internal object HomeDiscoveryPlanCodec {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val decodeTable = IntArray(128) { -1 }.also { table ->
        ALPHABET.forEachIndexed { index, char -> table[char.code] = index }
    }

    fun encode(plan: List<HomeShelfSpec>): String = plan.joinToString("\n") { spec ->
        listOf(spec.id, spec.title, spec.query, spec.scope.name).joinToString(".") { value ->
            encodeValue(value)
        }
    }

    fun decode(value: String): List<HomeShelfSpec> = value.lineSequence()
        .filter(String::isNotBlank)
        .mapNotNull { line ->
            runCatching {
                val fields = line.split(".").map(::decodeValue)
                if (fields.size != 4) return@runCatching null
                HomeShelfSpec(
                    id = fields[0],
                    title = fields[1],
                    query = fields[2],
                    scope = YoutubeSearchScope.valueOf(fields[3])
                )
            }.getOrNull()
        }
        .filter { it.id.isNotBlank() && it.title.isNotBlank() && it.query.isNotBlank() }
        .distinctBy { it.id }
        .toList()

    private fun encodeValue(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val output = StringBuilder((bytes.size * 4 + 2) / 3)
        var index = 0
        while (index < bytes.size) {
            val first = bytes[index++].toInt() and 0xff
            val hasSecond = index < bytes.size
            val second = if (hasSecond) bytes[index++].toInt() and 0xff else 0
            val hasThird = index < bytes.size
            val third = if (hasThird) bytes[index++].toInt() and 0xff else 0
            output.append(ALPHABET[first ushr 2])
            output.append(ALPHABET[((first and 0x03) shl 4) or (second ushr 4)])
            if (hasSecond) output.append(ALPHABET[((second and 0x0f) shl 2) or (third ushr 6)])
            if (hasThird) output.append(ALPHABET[third and 0x3f])
        }
        return output.toString()
    }

    private fun decodeValue(value: String): String {
        val output = ByteArray(value.length * 3 / 4 + 2)
        var buffer = 0
        var bits = 0
        var written = 0
        value.forEach { char ->
            require(char.code < decodeTable.size && decodeTable[char.code] >= 0)
            buffer = (buffer shl 6) or decodeTable[char.code]
            bits += 6
            if (bits >= 8) {
                bits -= 8
                output[written++] = ((buffer ushr bits) and 0xff).toByte()
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return String(output.copyOf(written), Charsets.UTF_8)
    }
}

internal object HomeDiscoveryCacheCodec {
    private const val NULL = "~"
    private const val FLAGS = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING

    fun encode(snapshot: HomeShelfSnapshot): String = listOf(
        snapshot.fetchedAtEpochMs.toString(),
        encodeTracks(snapshot.pool),
        encodeTracks(snapshot.displayedTracks),
        snapshot.history.joinToString(";") { encodeValue(it) }
    ).joinToString("\n")

    fun decode(value: String): HomeShelfSnapshot? = runCatching {
        val parts = value.split("\n", limit = 4)
        require(parts.size == 4)
        HomeShelfSnapshot(
            fetchedAtEpochMs = parts[0].toLong(),
            pool = decodeTracks(parts[1]),
            displayedTracks = decodeTracks(parts[2]),
            history = if (parts[3].isEmpty()) emptyList() else parts[3].split(";").map(::decodeValue).filterNotNull()
        )
    }.getOrNull()

    private fun encodeTracks(tracks: List<CatalogTrack>): String =
        tracks.joinToString(";") { track ->
            listOf(
                encodeValue(track.url),
                encodeValue(track.title),
                encodeValue(track.artist),
                encodeValue(track.thumbnailUrl),
                encodeValue(track.durationSeconds?.toString()),
                encodeValue(track.viewCount?.toString()),
                encodeValue(track.uploader)
            ).joinToString(".")
        }

    private fun decodeTracks(value: String): List<CatalogTrack> =
        if (value.isEmpty()) emptyList() else value.split(";").mapNotNull { row ->
            val fields = row.split(".")
            if (fields.size !in 6..7) return@mapNotNull null
            val values = fields.map(::decodeValue)
            val url = values[0] ?: return@mapNotNull null
            val title = values[1] ?: return@mapNotNull null
            CatalogTrack(
                url = url,
                title = title,
                artist = values[2],
                thumbnailUrl = values[3],
                durationSeconds = values[4]?.toLongOrNull(),
                viewCount = values[5]?.toLongOrNull(),
                uploader = values.getOrNull(6)
            )
        }

    private fun encodeValue(value: String?): String = value?.let {
        Base64.encodeToString(it.toByteArray(Charsets.UTF_8), FLAGS)
    } ?: NULL

    private fun decodeValue(value: String): String? =
        if (value == NULL) null else String(Base64.decode(value, FLAGS), Charsets.UTF_8)
}
