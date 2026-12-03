package com.nexus.music.catalog

import java.util.LinkedHashMap
import java.util.Locale

/** NewPipe search source with provider-owned continuation state. */
internal class NewPipeSearchSource(
    private val adapter: NewPipeStreamProviderAdapter
) : SearchSource {
    override val provider: StreamProvider = StreamProvider.NEWPIPE

    override suspend fun search(
        query: String,
        scope: YoutubeSearchScope,
        cursor: SearchCursor?
    ): SearchPage = adapter.searchPage(query, scope, cursor)
}

/**
 * Runs the exact user query first. Only a thin first page earns one conservative fallback query;
 * the original query and its continuation always remain primary.
 */
internal class AdaptiveSearchSource(
    private val delegate: SearchSource,
    private val minimumResultsBeforeExpansion: Int = DEFAULT_MINIMUM_RESULTS
) : SearchSource {
    override val provider: StreamProvider = delegate.provider

    override suspend fun search(
        query: String,
        scope: YoutubeSearchScope,
        cursor: SearchCursor?
    ): SearchPage {
        val primary = delegate.search(query, scope, cursor)
        if (cursor != null || primary.items.size >= minimumResultsBeforeExpansion) return primary

        val fallbackQuery = SearchQueryPlanner.fallbackQuery(query) ?: return primary
        val supplemental = delegate.search(fallbackQuery, scope, null)
        val unique = LinkedHashMap<String, CatalogTrack>()
        (primary.items + supplemental.items).forEach { track ->
            val id = track.videoId ?: return@forEach
            unique.putIfAbsent(id, track)
        }
        return primary.copy(items = unique.values.toList())
    }

    private companion object {
        const val DEFAULT_MINIMUM_RESULTS = 8
    }
}

/** Keeps fallback queries bounded and meaning-preserving rather than spraying keyword guesses. */
internal object SearchQueryPlanner {
    fun fallbackQuery(rawQuery: String): String? {
        val query = rawQuery.trim().replace(Regex("\\s+"), " ")
        if (query.isEmpty()) return null

        val unquoted = query.replace(Regex("[\"'“”‘’]"), "").trim()
        if (unquoted.isNotEmpty() && !unquoted.equals(query, ignoreCase = true)) return unquoted

        val punctuationRelaxed = query
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (punctuationRelaxed.isNotEmpty() && !punctuationRelaxed.equals(query, ignoreCase = true)) {
            return punctuationRelaxed
        }

        val tokens = query.split(' ').filter(String::isNotBlank)
        if (tokens.size >= 4) return tokens.dropLast(1).joinToString(" ")
        return null
    }
}

/** A small process-local LRU cache for successful provider pages. Failures are never cached. */
internal class SearchPageCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val nowEpochMs: () -> Long = System::currentTimeMillis
) {
    internal data class Key(
        val provider: StreamProvider,
        val normalizedQuery: String,
        val scope: YoutubeSearchScope
    )

    private data class Entry(val storedAtEpochMs: Long, val page: SearchPage)
    private val entries = LinkedHashMap<Key, Entry>(16, 0.75f, true)

    init {
        require(ttlMs > 0L)
        require(maxEntries > 0)
    }

    @Synchronized
    fun get(key: Key): SearchPage? {
        val entry = entries[key] ?: return null
        if (nowEpochMs() - entry.storedAtEpochMs >= ttlMs) {
            entries.remove(key)
            return null
        }
        return entry.page.copy(items = entry.page.items.toList())
    }

    @Synchronized
    fun put(key: Key, page: SearchPage) {
        entries[key] = Entry(nowEpochMs(), page.copy(items = page.items.toList()))
        while (entries.size > maxEntries) {
            val iterator = entries.entries.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            } else {
                break
            }
        }
    }

    private companion object {
        const val DEFAULT_TTL_MS = 3 * 60 * 1_000L
        const val DEFAULT_MAX_ENTRIES = 96
    }
}

/** Wraps a source with the shared in-memory first-page cache. Continuation requests stay live. */
internal class CachedSearchSource(
    private val delegate: SearchSource,
    private val cache: SearchPageCache
) : SearchSource {
    override val provider: StreamProvider = delegate.provider

    override suspend fun search(
        query: String,
        scope: YoutubeSearchScope,
        cursor: SearchCursor?
    ): SearchPage {
        if (cursor != null) return delegate.search(query, scope, cursor)
        val key = SearchPageCache.Key(
            provider = provider,
            normalizedQuery = query.trim().lowercase(Locale.ROOT),
            scope = scope
        )
        cache.get(key)?.let { return it }
        return delegate.search(query, scope, null).also { cache.put(key, it) }
    }
}

/** Relevance ordering within a provider page; stable ties preserve the provider's own ordering. */
internal object SearchResultRanker {
    fun rank(query: String, tracks: List<CatalogTrack>): List<CatalogTrack> {
        val normalizedQuery = normalize(query)
        val queryTokens = tokens(query)
        if (normalizedQuery.isBlank() || queryTokens.isEmpty() || tracks.size < 2) return tracks

        return tracks.withIndex().sortedWith(
            compareByDescending<IndexedValue<CatalogTrack>> { (_, track) ->
                score(normalizedQuery, queryTokens, track)
            }.thenBy { it.index }
        ).map { it.value }
    }

    private fun score(query: String, queryTokens: List<String>, track: CatalogTrack): Int {
        val title = normalize(track.title)
        val artist = normalize(track.artist.orEmpty())
        val titleTokens = tokens(track.title).toSet()
        val artistTokens = tokens(track.artist.orEmpty()).toSet()
        val titleMatches = queryTokens.count { it in titleTokens }
        val artistMatches = queryTokens.count { it in artistTokens }

        var score = titleMatches * 24 + artistMatches * 8
        score += if (title == query) 1_000 else if (title.contains(query)) 500 else 0
        score += if (artist == query || artist.contains(query)) 100 else 0
        score += (20 * (titleMatches + artistMatches)) / queryTokens.size
        return score
    }

    private fun tokens(value: String): List<String> = normalize(value)
        .split(' ')
        .filter { it.isNotBlank() }

    private fun normalize(value: String): String = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
}