package com.nexus.music.catalog

/** Adapts provider search to SearchSession, preserving native continuation cursors when offered. */
internal class AdapterSearchSource(
    private val adapter: StreamProviderAdapter
) : SearchSource {
    override val provider: StreamProvider = adapter.provider

    override suspend fun search(
        query: String,
        scope: YoutubeSearchScope,
        cursor: SearchCursor?
    ): SearchPage {
        val paged = adapter as? SearchPageProvider
        if (paged != null) return paged.searchPage(query, scope, cursor)
        require(cursor == null) { "This provider adapter does not expose a search continuation token." }
        return SearchPage(items = adapter.search(query, scope), nextCursor = null, hasMore = false)
    }
}
