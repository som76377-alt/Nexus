package com.nexus.music.playback

import android.os.Build
import android.os.SystemClock
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.nexus.music.performance.NexusPerformance
import com.nexus.music.recommendations.ListeningEventWriter
import com.nexus.music.recommendations.PlaybackListeningTracker
import com.nexus.music.performance.NexusOkHttpEventListener
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.nexus.music.BuildConfig
import com.nexus.music.catalog.AudioNetworkPolicy
import com.nexus.music.catalog.CatalogTrack
import com.nexus.music.catalog.NexusCatalog
import com.nexus.music.catalog.StreamAddressFamily
import com.nexus.music.catalog.StreamProvider
import com.nexus.music.rooms.AndroidRoomNetworkMonitor
import com.nexus.music.rooms.RoomsApi
import com.nexus.music.rooms.ServiceRoomController
import com.nexus.music.rooms.YoutubeRoomMediaResolver
import com.nexus.music.rooms.data.SupabaseRoomClock
import com.nexus.music.rooms.data.SupabaseRoomRepository
import com.nexus.music.rooms.domain.RoomController
import com.nexus.music.rooms.domain.RoomDiagnosticsDeviceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.EventListener
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Owns the one ExoPlayer, its MediaSession and the room coordinator.
 * Room synchronization is not tied to ListeningRoomActivity's lifetime.
 */
data class PlaybackRecoveryStatus(val message: String, val canRetry: Boolean)

class PlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var roomController: ServiceRoomController? = null
    private var roomsApi: RoomsApi? = null
    private var playbackNetworkRegistration: AutoCloseable? = null
    private lateinit var serviceScope: CoroutineScope
    private var listeningTracker: PlaybackListeningTracker? = null

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36 Nexus/0.1"

        private val activeRoomController = MutableStateFlow<RoomController?>(null)
        private val activeRoomsApi = MutableStateFlow<RoomsApi?>(null)
        private val mutableRecoveryStatus = MutableStateFlow<PlaybackRecoveryStatus?>(null)
        private var activeRecoveryRetry: (() -> Unit)? = null

        fun recoveryStatus(): StateFlow<PlaybackRecoveryStatus?> = mutableRecoveryStatus
        fun isRecoveryInProgress(): Boolean = mutableRecoveryStatus.value?.canRetry == false
        fun retryPlaybackRecovery() { activeRecoveryRetry?.invoke() }

        /** Process-local UI bridge; the controller and authenticated API remain service-owned. */
        fun currentRoomController(): RoomController? = activeRoomController.value

        suspend fun awaitRoomController(): RoomController =
            withTimeoutOrNull(SERVICE_BRIDGE_TIMEOUT_MS) {
                activeRoomController.filterNotNull().first()
            } ?: throw IOException("Playback service did not finish starting the room controller.")

        suspend fun awaitRoomsApi(): RoomsApi =
            withTimeoutOrNull(SERVICE_BRIDGE_TIMEOUT_MS) {
                activeRoomsApi.filterNotNull().first()
            } ?: throw IOException("Playback service did not finish starting the room API.")

        private const val SERVICE_BRIDGE_TIMEOUT_MS = 10_000L
        private const val PLAYER_WAKE_MODE = C.WAKE_MODE_NETWORK
    }

    @UnstableApi
    override fun onCreate() {
        super.onCreate()
        serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        val musicAudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val playbackHttpClient = OkHttpClient.Builder()
            .dns(StreamAddressFamily.dns)
            .eventListenerFactory(object : EventListener.Factory {
                override fun create(call: okhttp3.Call): EventListener =
                    if (NexusPerformance.isEnabled()) NexusOkHttpEventListener() else EventListener.NONE
            })
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder().header("User-Agent", USER_AGENT).build()
                )
            }
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .build()
        val httpDataSourceFactory = OkHttpDataSource.Factory(playbackHttpClient)
        val perStreamHeadersFactory = ResolvingDataSource.Factory(httpDataSourceFactory) { dataSpec ->
            StreamRequestHeaders.resolve(dataSpec)
        }
        val cachedDataSourceFactory = AudioCacheStore.dataSourceFactory(
            this,
            perStreamHeadersFactory
        )
        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(cachedDataSourceFactory)
        val renderersFactory = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)

        // The Media3 default waits for about 1 second of buffered audio before first output.
        // Start sooner when the first bytes arrive, while retaining a larger rebuffer threshold
        // so brief network jitter is less likely to interrupt ongoing playback.
        val playbackLoadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 50_000,
                /* bufferForPlaybackMs = */ 250,
                /* bufferForPlaybackAfterRebufferMs = */ 1_000
            )
            .build()

        val exoPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(playbackLoadControl)
            .setMediaSourceFactory(mediaSourceFactory)
            // Keep CPU and Wi-Fi available for streaming while background playback is active.
            .setWakeMode(PLAYER_WAKE_MODE)
            .build()
            .apply {
                setAudioAttributes(musicAudioAttributes, /* handleAudioFocus = */ true)
                setHandleAudioBecomingNoisy(true)
            }

        player = exoPlayer

        // Listening observation is service-owned so it continues when the Activity is backgrounded.
        val playbackListeningTracker = PlaybackListeningTracker()
        listeningTracker = playbackListeningTracker
        var recoveryReplacementMediaId: String? = null
        fun catalogTrack(item: MediaItem?): CatalogTrack? {
            item ?: return null
            val sourceId = item.mediaId.takeIf(String::isNotBlank) ?: return null
            val metadata = item.mediaMetadata
            val title = metadata.title?.toString()?.takeIf(String::isNotBlank) ?: return null
            val durationMs = exoPlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
            return CatalogTrack(
                url = sourceId,
                title = title,
                artist = metadata.artist?.toString()?.takeIf(String::isNotBlank),
                thumbnailUrl = metadata.artworkUri?.toString(),
                durationSeconds = durationMs.takeIf { it > 0L }?.div(1_000L),
                viewCount = null
            )
        }
        fun persistListeningSession(session: com.nexus.music.recommendations.ListeningSessionSummary?) {
            if (session != null) ListeningEventWriter.recordPlayback(this, session)
        }
        fun startListeningTrack(item: MediaItem?) {
            val track = catalogTrack(item)
            if (track == null) {
                persistListeningSession(
                    playbackListeningTracker.finishCurrent(System.currentTimeMillis())
                )
                return
            }
            val metadata = item!!.mediaMetadata
            val source = metadata.extras?.getString("nexus_playback_source") ?: "media_session"
            val elapsed = SystemClock.elapsedRealtime()
            persistListeningSession(
                playbackListeningTracker.startTrack(
                    track = track,
                    durationMs = (track.durationSeconds ?: 0L) * 1_000L,
                    source = source,
                    positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                    elapsedRealtimeMs = elapsed,
                    wallClockMs = System.currentTimeMillis()
                )
            )
        }
        val catalog = NexusCatalog.repository(this)
        val audioCacheLookup = PersistentAudioCacheLookup(this)
        val cachedAudioResolver = CachedAudioResolver(
            audioCacheLookup,
            catalog::resolveAudio,
            preferLowBitrate = { AudioNetworkPolicy.shouldPreferLowBitrate(this) }
        )
        val localStreamRecovery = LocalStreamRecovery(
            resolveNext = catalog::resolveAudioExcluding,
            isCurrentSource = { sourceUrl -> exoPlayer.currentMediaItem?.mediaId == sourceUrl },
            replaceLocally = { replacement, resumePositionMs, resumeWhenReady ->
                audioCacheLookup.rememberImmediately(replacement, System.currentTimeMillis())
                StreamRequestHeaders.replace(
                    replacement.audioUrl,
                    replacement.requestHeaders,
                    replacement.provider
                )
                val replacementItem = MediaItem.Builder()
                    .setMediaId(replacement.sourceUrl)
                    .setUri(replacement.audioUrl)
                    .setCustomCacheKey(AudioCachePolicy.cacheKey(replacement.sourceUrl, replacement.audioUrl))
                    .setMimeType(replacement.mimeType)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(replacement.title)
                            .setArtist(replacement.artist.orEmpty())
                            .setArtworkUri(replacement.thumbnailUrl?.let(android.net.Uri::parse))
                            .build()
                    )
                    .build()
                // Local-only repair: mutate the raw ExoPlayer, never the room-intent wrapper.
                recoveryReplacementMediaId = replacement.sourceUrl
                exoPlayer.setMediaItem(replacementItem, resumePositionMs)
                exoPlayer.prepare()
                exoPlayer.playWhenReady = resumeWhenReady
            }
        )
        val failedProvidersBySource = mutableMapOf<String, MutableSet<StreamProvider>>()
        var activeRecoverySource: String? = null
        fun hasValidatedNetwork(): Boolean {
            val connectivity = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = connectivity.activeNetwork ?: return false
            val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
            return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        var waitingForNetworkSource: String? = null
        playbackNetworkRegistration = AndroidRoomNetworkMonitor(this).register {
            serviceScope.launch {
                val waitingSource = waitingForNetworkSource
                if (waitingSource != null && hasValidatedNetwork() &&
                    exoPlayer.currentMediaItem?.mediaId == waitingSource
                ) {
                    waitingForNetworkSource = null
                    Log.i("NexusPlaybackRecovery", "network_restored source=$waitingSource; retrying")
                    activeRecoveryRetry?.invoke()
                }
            }
        }
        fun responseCode(cause: Throwable?): Int? {
            var current = cause
            val seen = mutableSetOf<Throwable>()
            while (current != null && seen.add(current)) {
                if (current is HttpDataSource.InvalidResponseCodeException) {
                    return current.responseCode
                }
                current = current.cause
            }
            return null
        }
        fun publishRecoveryFailure(sourceUrl: String) {
            if (exoPlayer.currentMediaItem?.mediaId != sourceUrl) return
            activeRecoverySource = sourceUrl
            if (!hasValidatedNetwork()) {
                waitingForNetworkSource = sourceUrl
                mutableRecoveryStatus.value = PlaybackRecoveryStatus(
                    message = "Waiting for internet connection…",
                    canRetry = false
                )
                Log.i("NexusPlaybackRecovery", "recovery_interrupted_offline source=$sourceUrl")
                // Close the race where connectivity returns just before the waiting state is set.
                if (hasValidatedNetwork() && waitingForNetworkSource == sourceUrl) {
                    waitingForNetworkSource = null
                    activeRecoveryRetry?.invoke()
                }
            } else {
                mutableRecoveryStatus.value = PlaybackRecoveryStatus(
                    message = "Couldn't recover audio.",
                    canRetry = true
                )
            }
        }
        fun attemptRecovery(
            sourceUrl: String,
            failedStreamUrl: String,
            excludedProviders: Set<StreamProvider>,
            resumePositionMs: Long,
            resumeWhenReady: Boolean
        ) {
            waitingForNetworkSource = null
            activeRecoverySource = sourceUrl
            mutableRecoveryStatus.value = PlaybackRecoveryStatus("Recovering audio…", canRetry = false)
            serviceScope.launch {
                try {
                    audioCacheLookup.evictFailed(sourceUrl, failedStreamUrl)
                    val recovered = localStreamRecovery.recover(
                        sourceUrl = sourceUrl,
                        excludedProviders = excludedProviders,
                        resumePositionMs = resumePositionMs,
                        resumeWhenReady = resumeWhenReady
                    )
                    if (recovered) {
                        mutableRecoveryStatus.value = null
                        activeRecoverySource = null
                        activeRecoveryRetry = null
                    } else {
                        publishRecoveryFailure(sourceUrl)
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    publishRecoveryFailure(sourceUrl)
                }
            }
        }
        exoPlayer.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioPositionAdvancing(
                eventTime: AnalyticsListener.EventTime,
                playoutStartSystemTimeMs: Long
            ) {
                exoPlayer.currentMediaItem?.mediaId?.let { sourceId ->
                    NexusPerformance.playbackEvent(
                        sourceId, "first_position_advance",
                        "playout_start_system_time_ms=" + playoutStartSystemTimeMs
                    )
                }
            }
        })
        exoPlayer.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val currentSource = mediaItem?.mediaId.orEmpty()
                val isRecoveryReplacement = recoveryReplacementMediaId == currentSource
                if (isRecoveryReplacement) {
                    recoveryReplacementMediaId = null
                    playbackListeningTracker.onStreamRecovery(
                        positionMs = exoPlayer.currentPosition,
                        elapsedRealtimeMs = SystemClock.elapsedRealtime()
                    )
                    return
                }
                failedProvidersBySource.keys.removeAll { it != currentSource }
                if (activeRecoverySource != null && currentSource != activeRecoverySource) {
                    mutableRecoveryStatus.value = null
                    activeRecoverySource = null
                    activeRecoveryRetry = null
                    waitingForNetworkSource = null
                }
                // This also captures automatic playlist transitions without Activity callbacks.
                startListeningTrack(mediaItem)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playbackListeningTracker.sample(
                    isPlaying = isPlaying,
                    positionMs = exoPlayer.currentPosition,
                    elapsedRealtimeMs = SystemClock.elapsedRealtime(),
                    durationMs = exoPlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
                )
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    playbackListeningTracker.onSeek(
                        positionMs = newPosition.positionMs,
                        elapsedRealtimeMs = SystemClock.elapsedRealtime()
                    )
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                // ExoPlayer emits IDLE as part of an error before recovery can replace the
                // failed stream. Keep the active listening session while playerError is set.
                if (playbackState == Player.STATE_ENDED ||
                    (playbackState == Player.STATE_IDLE &&
                        PlaybackListeningTracker.shouldFinishIdleSession(exoPlayer.playerError != null)
                    )
                ) {
                    persistListeningSession(
                        playbackListeningTracker.finishCurrent(System.currentTimeMillis())
                    )
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                // A failed stream is interrupted playback, not an intentional skip.
                playbackListeningTracker.markCurrentPlaybackBroken()
                val sourceAtFailure = exoPlayer.currentMediaItem?.mediaId.orEmpty()
                val recoveryReason = StreamRecoveryPolicy.classify(
                    errorCode = error.errorCode,
                    httpResponseCode = responseCode(error),
                    networkAvailable = hasValidatedNetwork()
                )
                if (recoveryReason == null) {
                    if (sourceAtFailure == activeRecoverySource) {
                        mutableRecoveryStatus.value = null
                        activeRecoverySource = null
                        activeRecoveryRetry = null
                        waitingForNetworkSource = null
                    }
                    return
                }
                val failedItem = exoPlayer.currentMediaItem ?: return
                val sourceUrl = failedItem.mediaId.takeIf(String::isNotBlank) ?: return
                val failedStreamUrl = failedItem.localConfiguration?.uri?.toString() ?: return
                val resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                val resumeWhenReady = exoPlayer.playWhenReady
                activeRecoveryRetry = {
                    if (exoPlayer.currentMediaItem?.mediaId == sourceUrl) {
                        failedProvidersBySource.remove(sourceUrl)
                        waitingForNetworkSource = null
                        attemptRecovery(
                            sourceUrl = sourceUrl,
                            failedStreamUrl = exoPlayer.currentMediaItem?.localConfiguration?.uri?.toString()
                                ?: failedStreamUrl,
                            excludedProviders = emptySet(),
                            resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                            resumeWhenReady = exoPlayer.playWhenReady
                        )
                    }
                }
                if (recoveryReason == StreamRecoveryReason.WAITING_FOR_NETWORK) {
                    waitingForNetworkSource = sourceUrl
                    activeRecoverySource = sourceUrl
                    mutableRecoveryStatus.value = PlaybackRecoveryStatus(
                        message = "Waiting for internet connection…",
                        canRetry = false
                    )
                    Log.i("NexusPlaybackRecovery", "waiting_for_network source=$sourceUrl")
                    // Recheck after registering the wait so a near-simultaneous network return
                    // cannot leave the failed item parked until another network transition.
                    if (hasValidatedNetwork() && waitingForNetworkSource == sourceUrl) {
                        waitingForNetworkSource = null
                        activeRecoveryRetry?.invoke()
                    }
                    return
                }
                val failedProvider = StreamRequestHeaders.providerForUrl(failedStreamUrl) ?: return
                val attempted = failedProvidersBySource.getOrPut(sourceUrl) { mutableSetOf() }
                if (!attempted.add(failedProvider)) {
                    publishRecoveryFailure(sourceUrl)
                    return
                }
                // Recovery changes only the raw ExoPlayer. It never calls the MediaSession
                // forwarding player, so it cannot publish a room command.
                attemptRecovery(
                    sourceUrl = sourceUrl,
                    failedStreamUrl = failedStreamUrl,
                    excludedProviders = attempted.toSet(),
                    resumePositionMs = resumePositionMs,
                    resumeWhenReady = resumeWhenReady
                )
            }
        })
        // Sampling on the player service keeps background audio sessions observable.
        serviceScope.launch {
            while (isActive) {
                playbackListeningTracker.sample(
                    isPlaying = exoPlayer.isPlaying,
                    positionMs = exoPlayer.currentPosition,
                    elapsedRealtimeMs = SystemClock.elapsedRealtime(),
                    durationMs = exoPlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
                )
                delay(1_000L)
            }
        }

        val playerPort = Media3RoomPlayerPort(exoPlayer)

        var roomDiagnosticSink: ((String, String) -> Unit)? = null
        val roomsApi = RoomsApi(this) { event, detail ->
            roomDiagnosticSink?.invoke(event, detail)
        }
        this.roomsApi = roomsApi
        activeRoomsApi.value = roomsApi
        val repository = SupabaseRoomRepository(roomsApi)
        val clock = SupabaseRoomClock(roomsApi)
        val mediaResolver = YoutubeRoomMediaResolver(cachedAudioResolver)
        val controller = ServiceRoomController(
            parentScope = serviceScope,
            repository = repository,
            player = playerPort,
            clock = clock,
            mediaResolver = mediaResolver,
            networkMonitor = AndroidRoomNetworkMonitor(this),
            diagnosticsDeviceInfo = RoomDiagnosticsDeviceInfo(
                appVersion = BuildConfig.VERSION_NAME,
                deviceModel = Build.MODEL,
                apiLevel = Build.VERSION.SDK_INT,
                wakeMode = PLAYER_WAKE_MODE
            )
        )
        roomController = controller
        roomDiagnosticSink = { event, detail -> controller.recordDiagnostic(event, detail) }
        activeRoomController.value = controller

        val sessionPlayer = RoomIntentForwardingPlayer(
            delegate = exoPlayer,
            recordIntent = playerPort::recordUserIntent,
            playbackPhase = controller::playbackPhase
        )
        mediaSession = MediaSession.Builder(this, sessionPlayer).build()
    }

    override fun onGetSession(
        controllerInfo: MediaSession.ControllerInfo
    ): MediaSession? = mediaSession

    // Keep Media3's platform-default task-removal behavior. Android stops a paused
    // MediaSessionService; ListeningRoomActivity persists the opaque room UUID and reattaches
    // after the app is reopened. Do not claim an indefinitely running paused service.

    override fun onDestroy() {
        playbackNetworkRegistration?.close()
        playbackNetworkRegistration = null
        if (activeRoomController.value === roomController) {
            activeRoomController.value = null
        }
        if (activeRoomsApi.value === roomsApi) {
            activeRoomsApi.value = null
        }
        roomsApi = null
        roomController?.close()
        roomController = null
        listeningTracker?.finishCurrent(System.currentTimeMillis())?.let {
            ListeningEventWriter.recordPlayback(this, it)
        }
        listeningTracker = null
        serviceScope.cancel()
        mutableRecoveryStatus.value = null
        activeRecoveryRetry = null
        mediaSession?.release()
        player?.release()
        mediaSession = null
        player = null
        super.onDestroy()
    }
}
