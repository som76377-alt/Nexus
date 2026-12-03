package com.nexus.music.catalog

/** Adapts configured first-page JSON provider search to SearchSession. */
internal class AdapterSearchSource(
    private val adapter: StreamProviderAdapter
) : SearchSource {
    override val provider: StreamProvider = adapter.provider

    override suspend fun search(
        query: String,
        scope: YoutubeSearchScope,
        cursor: SearchCursor?
    ): SearchPage {
        require(cursor == null) { "This provider adapter does not expose a search continuation token." }
        return SearchPage(items = adapter.search(query, scope), nextCursor = null, hasMore = false)
    }
}
