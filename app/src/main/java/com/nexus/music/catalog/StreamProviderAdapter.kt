package com.nexus.music.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.exceptions.ParsingException

/**
 * Provider boundary shared by catalogue search and playback resolution.
 * Implementations must return canonical source URLs and directly playable HTTPS audio URLs.
 */
interface StreamProviderAdapter {
    val provider: StreamProvider

    suspend fun search(
        query: String,
        scope: YoutubeSearchScope = YoutubeSearchScope.EVERYTHING
    ): List<CatalogTrack>

    suspend fun resolveAudio(videoUrl: String): ResolvedAudio

    /** Whether this adapter has a usable resolution endpoint in the current configuration. */
    fun isConfiguredForResolve(): Boolean = true

    /** Safe diagnostic summary; implementations must not include credentials or query strings. */
    fun configuredInstanceSummary(): String = provider.key
}

/**
 * Existing NewPipe implementation. Extraction remains serialized because NewPipe's downloader
 * is process-wide; this preserves the current working path while other adapters are added.
 */
class NewPipeStreamProviderAdapter(
    private val downloader: OkHttpDownloader = ExtractorRuntime.normalDownloader,
    private val preferLowBitrate: () -> Boolean = { false }
) : StreamProviderAdapter, SearchPageProvider {

    private data class Continuation(
        val queryHandler: SearchQueryHandler,
        val page: Page
    )
    override val provider: StreamProvider = StreamProvider.NEWPIPE

    override suspend fun search(
        query: String,
        scope: YoutubeSearchScope
    ): List<CatalogTrack> = searchPage(query, scope, null).items

    override suspend fun searchPage(
        query: String,
        scope: YoutubeSearchScope,
        cursor: SearchCursor?
    ): SearchPage = withContext(Dispatchers.IO) {
        require(query.trim().isNotEmpty()) { "Search query must not be blank." }
        try {
            ExtractorRuntime.withDownloader(downloader) {
                val service = NewPipe.getService(YOUTUBE_SERVICE_NAME)
                val pageResult = if (cursor == null) {
                    val normalizedQuery = query.trim()
                    val filters = scope.extractorFilter?.let(::listOf).orEmpty()
                    val queryHandler = service.searchQHFactory.fromQuery(normalizedQuery, filters, "")
                    val extractor = service.getSearchExtractor(queryHandler)
                    extractor.fetchPage()
                    val info = SearchInfo.getInfo(extractor)
                    Triple(info.relatedItems, info.nextPage, queryHandler)
                } else {
                    require(cursor.provider == provider) { "NewPipe cursor belongs to another provider." }
                    val continuation = cursor.token as? Continuation
                        ?: throw IllegalArgumentException("Invalid NewPipe continuation token.")
                    val page = SearchInfo.getMoreItems(service, continuation.queryHandler, continuation.page)
                    Triple(page.items, page.nextPage, continuation.queryHandler)
                }
                val nextPage = pageResult.second
                SearchPage(
                    items = pageResult.first.toCatalogTracks(),
                    nextCursor = nextPage?.let { SearchCursor(provider, Continuation(pageResult.third, it)) },
                    hasMore = nextPage != null
                )
            }
        } catch (error: ParsingException) {
            throw ProviderResponseException("NewPipe returned an invalid search response.", error)
        }
    }

    private fun List<InfoItem>.toCatalogTracks(): List<CatalogTrack> =
        filterIsInstance<StreamInfoItem>()
            .mapNotNull { item ->
                val url = item.url?.takeIf(CatalogUrlValidator::isValidHttpsUrl)
                    ?: return@mapNotNull null
                val metadata = TrackMetadataNormalizer.normalize(item.name.orEmpty(), item.uploaderName)
                CatalogTrack(
                    url = url,
                    title = metadata.title,
                    artist = metadata.artist,
                    thumbnailUrl = item.thumbnails.firstOrNull()?.url
                        ?.takeIf(CatalogUrlValidator::isValidHttpsUrl),
                    durationSeconds = item.duration.takeIf { it >= 0L },
                    viewCount = item.viewCount.takeIf { it >= 0L },
                    uploader = metadata.uploader
                )
            }

    /** Related stream items exposed by NewPipe for one listened seed. */
    suspend fun relatedTracks(videoUrl: String): List<CatalogTrack> = withContext(Dispatchers.IO) {
        require(CatalogUrlValidator.isValidHttpsUrl(videoUrl))
        try {
            ExtractorRuntime.withDownloader(downloader) {
                val service = NewPipe.getServiceByUrl(videoUrl)
                StreamInfo.getInfo(service, videoUrl).relatedItems.toCatalogTracks()
            }
        } catch (error: ParsingException) {
            throw ProviderResponseException("NewPipe related items could not be parsed.", error)
        }
    }

    override suspend fun resolveAudio(videoUrl: String): ResolvedAudio = withContext(Dispatchers.IO) {
        require(CatalogUrlValidator.isValidHttpsUrl(videoUrl)) {
            "A valid HTTPS video URL is required."
        }
        try {
            ExtractorRuntime.withDownloader(downloader) {
                val service = NewPipe.getServiceByUrl(videoUrl)
                val info = StreamInfo.getInfo(service, videoUrl)
                val canonicalSourceUrl = info.url.takeIf(CatalogUrlValidator::isValidHttpsUrl)
                    ?: throw ProviderResponseException("The source returned an invalid video URL.")
                val selected = AudioStreamSelector.bestPlayable(info.audioStreams, preferLowBitrate())
                    ?: throw ProviderContentException("No directly playable audio stream was returned for this item.")

                val metadata = TrackMetadataNormalizer.normalize(info.name, info.uploaderName)
                ResolvedAudio(
                    sourceUrl = canonicalSourceUrl,
                    title = metadata.title,
                    artist = metadata.artist,
                    thumbnailUrl = info.thumbnails.firstOrNull()?.url
                        ?.takeIf(CatalogUrlValidator::isValidHttpsUrl),
                    durationSeconds = info.duration.takeIf { it >= 0L },
                    audioUrl = selected.content,
                    averageBitrate = selected.averageBitrate.takeIf { it > 0 },
                    mimeType = selected.format?.mimeType,
                    uploader = metadata.uploader
                )
            }
        } catch (error: ParsingException) {
            throw ProviderResponseException("NewPipe returned an invalid stream response.", error)
        }
    }

    private companion object {
        const val YOUTUBE_SERVICE_NAME = "YouTube"
    }
}
