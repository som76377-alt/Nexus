package com.nexus.music.catalog

import android.content.Context
import com.nexus.music.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job

/**
 * Owns the process-wide catalogue instance used by UI search and playback.
 * Provider instance lists are loaded from persistent cache immediately and refreshed off-main.
 */
object NexusCatalog {
    @Volatile
    private var sharedRepository: YoutubeCatalogRepository? = null

    @Volatile
    private var sharedSearchAdapters: List<StreamProviderAdapter> = emptyList()

    private val discoveryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun repository(context: Context): YoutubeCatalogRepository =
        sharedRepository ?: synchronized(this) {
            sharedRepository ?: createRepository(context.applicationContext).also {
                sharedRepository = it
            }
        }

    /** Uses NewPipe's native related-items feed; no other provider is substituted here. */
    suspend fun relatedTracks(context: Context, videoUrl: String, operationTimeoutMs: Long = 5_000L): List<CatalogTrack> {
        repository(context)
        val adapter = sharedSearchAdapters.firstOrNull { it.provider == StreamProvider.NEWPIPE }
            as? NewPipeStreamProviderAdapter ?: NewPipeStreamProviderAdapter()
        val owner = currentCoroutineContext()[Job]
        return withContext(ExtractorPriorityContext(ExtractorWorkPriority.RECOMMENDATION, owner, operationTimeoutMs)) {
            adapter.relatedTracks(videoUrl)
        }
    }

    fun searchSources(context: Context, scope: YoutubeSearchScope): List<SearchSource> {
        val repository = repository(context)
        val newPipe = sharedSearchAdapters.firstOrNull { it.provider == StreamProvider.NEWPIPE }
        val sources = mutableListOf<SearchSource>(
            newPipe?.let(::AdapterSearchSource) ?: RepositorySearchSource(repository)
        )
        val apiKey = BuildConfig.YOUTUBE_DATA_API_KEY.trim()
        if (apiKey.isNotEmpty()) sources += YoutubeDataApiSearchSource(apiKey)
        sharedSearchAdapters.filterIsInstance<JsonApiStreamProviderAdapter>()
            .filter { it.hasConfiguredEndpoints() }
            .filter { it.provider != StreamProvider.INVIDIOUS || scope != YoutubeSearchScope.MUSIC_SONGS }
            .forEach { sources += AdapterSearchSource(it) }
        return sources.distinctBy { it.provider }
    }

    private fun createRepository(context: Context): YoutubeCatalogRepository {
        val discovery = ProviderInstanceDiscovery(context)
        val configuredPiped = parseEndpoints(BuildConfig.PIPED_API_ENDPOINTS)
        val configuredInvidious = parseEndpoints(BuildConfig.INVIDIOUS_API_ENDPOINTS)

        val preferLowBitrate = { AudioNetworkPolicy.shouldPreferLowBitrate(context) }
        val piped = PipedStreamProviderAdapter(
            (configuredPiped + discovery.cachedEndpoints(StreamProvider.PIPED)).distinct(),
            preferLowBitrate = preferLowBitrate
        )
        val invidious = InvidiousStreamProviderAdapter(
            (configuredInvidious + discovery.cachedEndpoints(StreamProvider.INVIDIOUS)).distinct(),
            preferLowBitrate = preferLowBitrate
        )
        val adapters = listOf<StreamProviderAdapter>(
            NewPipeStreamProviderAdapter(preferLowBitrate = preferLowBitrate),
            piped,
            invidious
        )
        sharedSearchAdapters = adapters
        val remoteConfig = RemoteProviderConfiguration(context)
        val initialOrder = remoteConfig.current().enabledOrder
        val order = initialOrder.ifEmpty { StreamProvider.parseOrder(BuildConfig.STREAM_PROVIDER_ORDER) }
        val resolver = ProviderResolverChain(
            adapters = adapters,
            healthStore = SharedPreferencesProviderHealthStore(context),
            providerOrder = order,
            hedgeDelayProvider = { AudioNetworkPolicy.providerHedgeDelayMs(context) }
        )

        // Directory refresh never blocks activity startup or a playback-service call.
        discoveryScope.launch {
            remoteConfig.refresh().let { updated -> resolver.updateProviderOrder(updated.enabledOrder) }
            while (true) {
                kotlinx.coroutines.delay(REMOTE_CONFIG_REFRESH_INTERVAL_MS)
                remoteConfig.refresh().let { updated -> resolver.updateProviderOrder(updated.enabledOrder) }
            }
        }

        discoveryScope.launch {
            discovery.refreshIfStale { provider, discovered ->
                when (provider) {
                    StreamProvider.PIPED -> piped.updateEndpoints((configuredPiped + discovered).distinct())
                    StreamProvider.INVIDIOUS ->
                        invidious.updateEndpoints((configuredInvidious + discovered).distinct())
                    StreamProvider.NEWPIPE, StreamProvider.YOUTUBE_DATA_API -> Unit
                }
            }
        }

        return YoutubeCatalogRepository(adapter = ResolverChainStreamProviderAdapter(resolver))
    }

    private const val REMOTE_CONFIG_REFRESH_INTERVAL_MS = 6 * 60 * 60 * 1000L

    private fun parseEndpoints(value: String): List<String> =
        value.split(',')
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
}
