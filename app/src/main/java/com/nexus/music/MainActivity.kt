package com.nexus.music

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.PopupMenu
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.Player
import coil3.load
import com.nexus.music.catalog.CatalogTrack
import com.nexus.music.blend.TasteProfileComputer
import com.nexus.music.library.LocalLibraryStore
import com.nexus.music.ui.LibraryView
import com.nexus.music.ui.NexusUi
import com.nexus.music.ui.BottomLayoutGeometry
import com.nexus.music.ui.NowPlayingView
import com.nexus.music.ui.NexusDesignSystem
import com.nexus.music.ui.SearchPanel
import com.nexus.music.ui.YouView
import com.nexus.music.ui.PlaylistHubView
import com.nexus.music.ui.NexusExperienceSettings
import com.nexus.music.ui.NexusHaptics
import com.nexus.music.ui.MaterialSurface
import com.nexus.music.ui.DebugJankMonitor
import com.nexus.music.ui.HomeDiscoveryCategory
import com.nexus.music.ui.HomeDiscoveryGroup
import com.nexus.music.recommendations.GenreBucket
import com.nexus.music.recommendations.RecommendationHistoryStore
import com.nexus.music.recommendations.RecommendationCacheStore
import com.nexus.music.recommendations.ListeningSignalReader
import com.nexus.music.recommendations.LastFmSimilarTrackSource
import com.nexus.music.recommendations.RecommendationRanker
import com.nexus.music.recommendations.ForYouResultPolicy
import com.nexus.music.recommendations.RankedForYouTrack
import com.nexus.music.catalog.ResolvedAudio
import com.nexus.music.catalog.AudioNetworkPolicy
import com.nexus.music.catalog.NexusCatalog
import com.nexus.music.catalog.SearchSessionManager
import com.nexus.music.catalog.RepositorySearchSource
import com.nexus.music.catalog.YoutubeCatalogRepository
import com.nexus.music.catalog.YoutubeSearchScope
import com.nexus.music.catalog.ExtractorWorkPriority
import com.nexus.music.catalog.ExtractorWorkPreemptedException
import com.nexus.music.catalog.TrackMetadataNormalizer
import com.nexus.music.catalog.normalizeArtistName
import com.nexus.music.catalog.HomeDiscoveryEngine
import com.nexus.music.catalog.HomeDiscoveryMemoryStore
import com.nexus.music.catalog.HomeDiscoveryCacheStore
import com.nexus.music.catalog.HomeShelfRefreshRunner
import com.nexus.music.catalog.HomeShelfSnapshot
import com.nexus.music.catalog.HomeShelfSpec
import com.nexus.music.catalog.RecommendationCardOrder
import com.nexus.music.catalog.refreshedHomeShelfSnapshot
import com.nexus.music.rooms.ListeningRoomScreen
import com.nexus.music.playback.PlaybackConnection
import com.nexus.music.playback.PlaybackSnapshot
import com.nexus.music.playback.PlaybackService
import com.nexus.music.playback.CachedAudioResolver
import com.nexus.music.playback.PersistentAudioCacheLookup
import com.nexus.music.playback.AudioPrefetchCoordinator
import com.nexus.music.performance.NexusPerformance
import com.nexus.music.update.GitHubReleaseUpdater
import com.nexus.music.update.InstallPermissionRequiredException
import com.nexus.music.update.NexusUpdate
import com.nexus.music.update.NexusUpdateInstaller
import com.nexus.music.update.NexusUpdateScheduler
import com.nexus.music.update.UpdateCheckResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import kotlin.random.Random

/**
 * The outer content viewport is normally scrollable for Home/Search. Rooms instead
 * owns a fixed screen compartment; its message ScrollView handles all chat scrolling.
 * Disabling rectangle requests also prevents the focused composer from shifting the
 * whole room compartment when the IME opens.
 */
private class RoomPageScrollView(context: android.content.Context) : ScrollView(context) {
    var pageScrollingEnabled: Boolean = true

    override fun onInterceptTouchEvent(event: android.view.MotionEvent): Boolean =
        if (pageScrollingEnabled) super.onInterceptTouchEvent(event) else false

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean =
        if (pageScrollingEnabled) super.onTouchEvent(event) else false

    override fun requestChildRectangleOnScreen(
        child: View,
        rectangle: android.graphics.Rect,
        immediate: Boolean
    ): Boolean = if (pageScrollingEnabled) {
        super.requestChildRectangleOnScreen(child, rectangle, immediate)
    } else {
        false
    }
}

class MainActivity : Activity() {
    private data class DiscoveryBucket(
        val id: String,
        val label: String,
        val query: String,
        val scope: YoutubeSearchScope
    )
    private data class DiscoveryShelf(
        val id: String,
        val title: String,
        val buckets: List<DiscoveryBucket>
    )
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repository by lazy { NexusCatalog.repository(this) }
    private var searchSessionManager: SearchSessionManager? = null
    private var activeSearchSession: com.nexus.music.catalog.SearchSession? = null
    private var searchLoadMoreJob: Job? = null
    private fun searchSessions(scope: YoutubeSearchScope): SearchSessionManager =
        SearchSessionManager(activityScope, NexusCatalog.searchSources(this, scope))
    private val libraryStore by lazy { LocalLibraryStore(this) }
    private val updateChecker by lazy { GitHubReleaseUpdater() }
    private val progressHandler = Handler(Looper.getMainLooper())

    private lateinit var rootContainer: FrameLayout
    private lateinit var searchPanel: SearchPanel
    private lateinit var homeShelvesContainer: LinearLayout
    private lateinit var updateButton: Button
    private lateinit var updateStatusText: TextView
    private lateinit var updatePanel: LinearLayout
    private lateinit var updateProgressContainer: LinearLayout
    private lateinit var updateProgressText: TextView
    private lateinit var updateProgressBar: ProgressBar
    private lateinit var playerArtwork: ImageView
    private lateinit var playerTitle: TextView
    private lateinit var playerSubtitle: TextView
    private lateinit var playPauseButton: ImageButton
    private lateinit var playerRetryButton: Button
    private lateinit var playbackProgress: SeekBar
    private lateinit var miniPlayerContainer: LinearLayout
    private lateinit var nowPlayingView: NowPlayingView
    private lateinit var mainScroll: RoomPageScrollView
    private lateinit var roomViewport: FrameLayout
    private lateinit var homeContent: LinearLayout
    private lateinit var searchContent: LinearLayout
    private lateinit var bottomControlsHost: LinearLayout
    private lateinit var bottomNavigationHost: LinearLayout
    private lateinit var bottomNavigation: NexusUi.BottomNavigation
    private var roomScreen: ListeningRoomScreen? = null
    private var jankMonitor: DebugJankMonitor? = null
    private val experienceSettings by lazy { NexusExperienceSettings(this) }
    private val recommendationHistory by lazy { RecommendationHistoryStore(this) }
    private val recommendationCache by lazy { RecommendationCacheStore(this) }
    private val discoveryShelves by lazy { readDiscoveryShelves() }
    private var recommendationStatusText: TextView? = null
    private var forYouStatusText: TextView? = null
    private var forYouDebugText: TextView? = null
    private var pickedForYouSection: LinearLayout? = null
    private val displayedRecommendationIds = LinkedHashSet<String>()
    private var recommendationReasons: Map<String, String> = emptyMap()
    private var lastForYouResult: List<CatalogTrack> = emptyList()
    private val searchResultCache = LinkedHashMap<String, List<CatalogTrack>>()
    private val recommendationHistoryWriteMutex = Mutex()
    private var recommendationsGeneration = 0L
    private var lastHomeBucketIds: List<String> = emptyList()
    private var recommendationsJob: Job? = null
    private val homeCache by lazy { HomeDiscoveryCacheStore(this) }
    private val homeDiscoveryMemory by lazy { HomeDiscoveryMemoryStore(this) }
    private var homeShelfSpecs: List<HomeShelfSpec> = emptyList()
    private var nextHomeShelfIndex = 0
    private var homePageLoading = false
    private var homeDiscoveryExcludedIds: Set<String> = emptySet()
    private val homeSnapshots = mutableMapOf<String, HomeShelfSnapshot>()
    private data class RecommendationTilePlacement(
        val track: CatalogTrack,
        val tile: View,
        val row: LinearLayout,
        val horizontal: android.widget.HorizontalScrollView,
        val index: Int,
        val scrollX: Int
    )
    private val recommendationTilePlacements = mutableListOf<RecommendationTilePlacement>()
    private val dismissedRecommendationPlacements = mutableMapOf<String, List<RecommendationTilePlacement>>()
    private val blockedRecommendationPlacements = mutableMapOf<String, List<RecommendationTilePlacement>>()
    private val audioPrefetch by lazy {
        AudioPrefetchCoordinator(
            scope = activityScope,
            resolveInBackground = { sourceUrl ->
                CachedAudioResolver(
                    PersistentAudioCacheLookup(this),
                    { url -> repository.resolveAudioWithPriority(url, ExtractorWorkPriority.BACKGROUND) },
                    preferLowBitrate = { AudioNetworkPolicy.shouldPreferLowBitrate(this) }
                ).resolve(sourceUrl)
            },
            promoteInFlight = { job -> repository.promoteAudioResolution(job); Unit }
        )
    }
    private var playbackResolutionJob: Job? = null
    private var playbackSelectionGeneration = 0L
    private var activeContentKey = "home"
    private var navigationBottomInsetPx = 0
    private var navigationLeftInsetPx = 0
    private var navigationRightInsetPx = 0
    private var imeBottomInsetPx = 0
    private var homeScrollPosition = 0
    private var lastHomeScrollY = 0
    private var searchScrollPosition = 0

    private var playbackConnection: PlaybackConnection? = null
    private var updateCheckJob: Job? = null
    private var downloadJob: Job? = null
    private var pendingUpdate: NexusUpdate? = null
    private var requiresCleanInstall = false
    private var selectedScope = YoutubeSearchScope.EVERYTHING
    private var searchJob: Job? = null
    private var searchGeneration = 0L
    private var youRenderGeneration = 0L
    private var isSeeking = false
    private var pendingSeekPositionMs: Long? = null
    private var isActivityStarted = false
    private var lastPlaybackSnapshot = PlaybackSnapshot(connected = false)
    private var lastSearchResults: List<CatalogTrack> = emptyList()
    private var backInvokedCallback: android.window.OnBackInvokedCallback? = null

    private val screenBackground = NexusDesignSystem.Palette.canvas
    private val surface = NexusDesignSystem.Palette.surface
    private val surfaceRaised = NexusDesignSystem.Palette.raised
    private val accent = NexusDesignSystem.Palette.muted
    private val primaryText = NexusDesignSystem.Palette.foreground
    private val secondaryText = NexusDesignSystem.Palette.muted

    private val progressTicker = object : Runnable {
        override fun run() {
            if (!isActivityStarted || isFinishing || isDestroyed) return
            playbackConnection?.let { updatePlaybackUi(it.snapshot()) }
        }
    }

    /** Position polling is needed only while audio is advancing and this screen is visible. */
    private fun scheduleProgressTicker(snapshot: PlaybackSnapshot) {
        progressHandler.removeCallbacks(progressTicker)
        if (isActivityStarted && snapshot.isPlaying && !isFinishing && !isDestroyed) {
            progressHandler.postDelayed(progressTicker, 500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val startupStartedAtMs = SystemClock.elapsedRealtime()
        super.onCreate(savedInstanceState)
        window.statusBarColor = screenBackground
        window.navigationBarColor = screenBackground
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val root = MaterialSurface(this, MaterialSurface.Role.CANVAS)
        rootContainer = root
        val base = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(screenBackground)
        }
        val scroll = RoomPageScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        mainScroll = scroll
        scroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            val movedDown = scrollY > lastHomeScrollY
            if (activeContentKey == "home") lastHomeScrollY = scrollY
            if (scroll.childCount > 0 &&
                scrollY + scroll.height >= scroll.getChildAt(0).height - dp(420)
            ) {
                if (activeContentKey == "search") {
                    val session = activeSearchSession
                    if (session != null && session.state.value.hasMore &&
                        !session.state.value.isLoadingMore && searchLoadMoreJob?.isActive != true
                    ) {
                        searchLoadMoreJob = activityScope.launch { session.loadMore() }
                    }
                }
                // Page only in response to downward user movement. Layout changes, cache
                // renders and programmatic scroll restoration must never start a new page.
                if (activeContentKey == "home" && movedDown &&
                    scrollY + scroll.height >= scroll.getChildAt(0).height - dp(260)
                ) loadMoreHomeShelves()
            }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
        }
        homeContent = content

        content.addView(com.nexus.music.ui.HomeDiscoveryView(
            context = this,
            onSaved = { showLibrary("Saved", libraryStore.savedTracks(), allowRemove = true) },
            onHistory = { showLibrary("History", libraryStore.recentTracks(), allowRemove = false) },
            onPlaylists = ::showPlaylists,
            onBlend = ::showBlend,
            partnerConnected = false,
            categories = discoveryShelves.map { shelf ->
                HomeDiscoveryGroup(
                    title = shelf.title,
                    categories = shelf.buckets.map { bucket ->
                        HomeDiscoveryCategory(bucket.id, bucket.label, bucket.query, bucket.scope)
                    }
                )
            },
            onCategorySelected = ::openDiscoveryCategory
        ), verticalParams(8))

        homeShelvesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(homeShelvesContainer, verticalParams(18))

        updatePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(surface, NexusDesignSystem.Shape.large)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            visibility = View.GONE
        }
        val updateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        updateStatusText = text("Checking for updates…", 12f, secondaryText, maxLines = 2)
        updateRow.addView(updateStatusText, LinearLayout.LayoutParams(0, -2, 1f))
        updateButton = Button(this).apply {
            text = "Download"
            textSize = 11f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setTextColor(primaryText)
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(surfaceRaised, NexusDesignSystem.Shape.control)
            setPadding(dp(12), 0, dp(12), 0)
            visibility = View.GONE
            setOnClickListener {
                val update = pendingUpdate
                when {
                    requiresCleanInstall -> showCleanInstallInstructions()
                    update != null -> installUpdate(update)
                    else -> checkForUpdates()
                }
            }
        }
        updateRow.addView(updateButton, LinearLayout.LayoutParams(-2, dp(48)).apply {
            marginStart = dp(10)
        })
        updatePanel.addView(updateRow)

        updateProgressContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        updateProgressText = text("Preparing download…", 11f, secondaryText).apply {
            setPadding(0, dp(8), 0, dp(3))
        }
        updateProgressContainer.addView(updateProgressText)
        updateProgressBar = ProgressBar(
            this,
            null,
            android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progress = 0
            isIndeterminate = false
            progressTintList = ColorStateList.valueOf(accent)
            progressBackgroundTintList = ColorStateList.valueOf(surfaceRaised)
        }
        updateProgressContainer.addView(updateProgressBar, LinearLayout.LayoutParams(-1, dp(9)))
        updatePanel.addView(updateProgressContainer)
        scroll.addView(content)
        base.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        // Rooms must not be a child of the outer ScrollView. ScrollView measures its
        // child with an unbounded vertical spec; MATCH_PARENT + weighted descendants
        // therefore does not create a true viewport and the room can grow with chat.
        // Give Rooms a separate, directly bounded sibling viewport instead.
        roomViewport = FrameLayout(this).apply {
            visibility = View.GONE
            clipChildren = true
            clipToPadding = true
        }
        base.addView(roomViewport, LinearLayout.LayoutParams(-1, 0, 1f))
        miniPlayerContainer = buildPlayerPanel().apply { visibility = View.GONE }
        bottomNavigationHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
            background = null
        }
        bottomNavigation = buildBottomNavigation()
        bottomNavigationHost.addView(
            bottomNavigation,
            LinearLayout.LayoutParams(-1, dp(NexusUi.Spacing.navigationHeight))
        )
        bottomControlsHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            background = null
        }
        miniPlayerContainer.layoutParams = LinearLayout.LayoutParams(
            dp(336),
            dp(84)
        ).apply {
            bottomMargin = dp(NexusUi.Spacing.bottomControlsGap)
        }
        bottomControlsHost.addView(miniPlayerContainer)
        bottomControlsHost.addView(
            bottomNavigationHost,
            LinearLayout.LayoutParams(-1, dp(NexusUi.Spacing.navigationHeight))
        )
        bottomControlsHost.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateMainScrollBottomPadding()
        }
        root.addView(base, FrameLayout.LayoutParams(-1, -1))
        root.addView(
            bottomControlsHost,
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(NexusUi.Spacing.bottomControlsEdgeInset)
            }
        )
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateAdaptiveNavigationBounds(navigationLeftInsetPx, navigationRightInsetPx)
        }
        setContentView(root)
        when {
            intent.getBooleanExtra(EXTRA_OPEN_YOU, false) -> showYou()
            intent.getBooleanExtra(EXTRA_OPEN_SEARCH, false) -> showSearch()
            intent.getBooleanExtra(EXTRA_OPEN_LIBRARY, false) -> showLibrary("Saved", libraryStore.savedTracks(), allowRemove = true)
            else -> showHome()
        }
        loadHomeShelves()
        registerBackNavigation()
        applySystemBarInsets(base)
        connectPlaybackService()
        activityScope.launch(Dispatchers.IO) {
            NexusUpdateScheduler.disableBackgroundUpdates(applicationContext)
        }
        root.post {
            if (!isDestroyed) {
                if (BuildConfig.DEBUG) {
                    android.util.Log.d(
                        "NexusPerformance",
                        "activity_content_ready_ms=${SystemClock.elapsedRealtime() - startupStartedAtMs}"
                    )
                }
                reportFullyDrawn()
            }
        }
    }

    private fun registerBackNavigation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val callback = android.window.OnBackInvokedCallback {
                if (::nowPlayingView.isInitialized && nowPlayingView.visibility == View.VISIBLE) {
                    nowPlayingView.visibility = View.GONE
                } else if (activeContentKey != "home") {
                    showHome()
                } else {
                    finishAffinity()
                }
            }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                callback
            )
            backInvokedCallback = callback
        }
    }

    /**
     * Size both floating controls from the same safe window width.
     * Their vertical relationship is owned by bottomControlsHost, not separate bottom offsets.
     */
    private fun updateAdaptiveNavigationBounds(
        safeLeft: Int = navigationLeftInsetPx,
        safeRight: Int = navigationRightInsetPx
    ) {
        if (!::bottomControlsHost.isInitialized || !::bottomNavigationHost.isInitialized ||
            !::bottomNavigation.isInitialized || !::miniPlayerContainer.isInitialized
        ) return
        val dockWidth = BottomLayoutGeometry.dockWidth(
            availableWidthPx = rootContainer.width,
            safeLeftPx = safeLeft,
            safeRightPx = safeRight,
            sideInsetPx = dp(16),
            maxDockWidthPx = dp(336)
        )
        if (rootContainer.width <= 0 || dockWidth <= 0) return

        bottomControlsHost.setPadding(safeLeft, 0, safeRight, 0)
        val playerParams = miniPlayerContainer.layoutParams as? LinearLayout.LayoutParams
            ?: return
        playerParams.width = dockWidth
        playerParams.height = dp(84)
        playerParams.bottomMargin = dp(NexusUi.Spacing.bottomControlsGap)
        miniPlayerContainer.layoutParams = playerParams

        val navigationHostParams = bottomNavigationHost.layoutParams as? LinearLayout.LayoutParams
            ?: return
        navigationHostParams.width = -1
        navigationHostParams.height = dp(NexusUi.Spacing.navigationHeight)
        navigationHostParams.gravity = Gravity.CENTER_HORIZONTAL
        bottomNavigationHost.layoutParams = navigationHostParams

        val dockParams = bottomNavigation.layoutParams as? LinearLayout.LayoutParams
            ?: return
        dockParams.width = dockWidth
        dockParams.height = dp(NexusUi.Spacing.navigationHeight)
        dockParams.gravity = Gravity.CENTER
        dockParams.leftMargin = 0
        dockParams.rightMargin = 0
        bottomNavigation.layoutParams = dockParams
        updateMainScrollBottomPadding()
    }

    /**
     * Keep scrollable content clear of the measured bottom stack and its system-bar offset.
     * Values are recomputed from the measured host; no fixed player/navigation height estimate.
     */
    private fun updateMainScrollBottomPadding() {
        if (!::mainScroll.isInitialized || !::bottomControlsHost.isInitialized) return
        val hostParams = bottomControlsHost.layoutParams as? FrameLayout.LayoutParams
        // The host itself is already shortened by the IME inset. Subtract that same
        // inset from the dock margin so the keyboard area is reserved exactly once.
        val bottomMarginExcludingIme = (
            (hostParams?.bottomMargin ?: 0) - imeBottomInsetPx
        ).coerceAtLeast(0)
        val desiredPadding = BottomLayoutGeometry.contentBottomPadding(
            controlsHeightPx = bottomControlsHost.height,
            bottomMarginPx = bottomMarginExcludingIme,
            extraClearancePx = dp(NexusUi.Spacing.bottomContentClearance)
        )
        if (mainScroll.paddingBottom != desiredPadding) {
            mainScroll.setPadding(
                mainScroll.paddingLeft,
                mainScroll.paddingTop,
                mainScroll.paddingRight,
                desiredPadding
            )
        }
        // The Rooms viewport is not scrollable, so reserve the dock's measured area
        // in its own bounds rather than letting the room panel sit underneath it.
        if (::roomViewport.isInitialized && roomViewport.paddingBottom != desiredPadding) {
            roomViewport.setPadding(0, 0, 0, desiredPadding)
        }
    }

    private fun buildBottomNavigation(selected: NexusUi.NavigationTab = NexusUi.NavigationTab.HOME): NexusUi.BottomNavigation =
        NexusUi.bottomNavigation(
            context = this,
            selected = selected,
            onHome = ::showHome,
            onSearch = ::showSearch,
            onRoom = ::openRoomPage,
            onYou = ::showYou
        )

    private fun ensureSearchContent() {
        if (::searchContent.isInitialized) return

        searchPanel = SearchPanel(
            context = this,
            initialScope = selectedScope,
            onSearchRequested = ::performSearch,
            onScopeSelected = ::selectScope
        )
        searchContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(7), dp(7), dp(7), dp(24))
        }
        val headingPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.rgb(6, 7, 8))
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.argb(150, 218, 222, 226))
            }
            setPadding(dp(18), dp(13), dp(18), dp(13))
            addView(text("Search", 23f, primaryText, bold = true))
        }
        searchContent.addView(headingPanel, verticalParams(0))
        searchContent.addView(searchPanel, verticalParams(8))
    }

    private fun ensureNowPlayingView(): NowPlayingView {
        if (!::nowPlayingView.isInitialized) {
            nowPlayingView = NowPlayingView(
                context = this,
                onClose = { nowPlayingView.visibility = View.GONE },
                onToggle = {
                    if (::nowPlayingView.isInitialized) {
                        NexusHaptics.confirm(nowPlayingView, experienceSettings)
                    }
                    playbackConnection?.togglePlayback()
                },
                onSeek = {
                    if (::nowPlayingView.isInitialized) {
                        NexusHaptics.seekStep(nowPlayingView, experienceSettings)
                    }
                    playbackConnection?.seekTo(it)
                }
            ).apply {
                visibility = View.GONE
                render(lastPlaybackSnapshot)
            }
            rootContainer.addView(nowPlayingView, FrameLayout.LayoutParams(-1, -1))
        }
        return nowPlayingView
    }

    private fun displayContent(view: View, key: String) {
        if (activeContentKey == "rooms" && key != "rooms") roomScreen?.onPageHidden()
        if (mainScroll.childCount > 0) {
            when (activeContentKey) {
                "home" -> homeScrollPosition = mainScroll.scrollY
                "search" -> searchScrollPosition = mainScroll.scrollY
            }
        }
        activeContentKey = key
        if (key == "rooms") {
            // A ScrollView never provides a bounded height to its direct child while
            // measuring content. Do not host this screen inside it: use the sibling
            // viewport, whose height is constrained by the Activity's available area.
            mainScroll.visibility = View.GONE
            roomViewport.visibility = View.VISIBLE
            roomViewport.removeAllViews()
            roomViewport.addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            roomScreen?.onPageShown()
        } else {
            roomViewport.visibility = View.GONE
            roomViewport.removeAllViews()
            mainScroll.visibility = View.VISIBLE
            mainScroll.pageScrollingEnabled = true
            mainScroll.clipToPadding = false
            mainScroll.removeAllViews()
            mainScroll.addView(
                view,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            val restorePosition = when (key) {
                "home" -> homeScrollPosition
                "search" -> searchScrollPosition
                else -> 0
            }
            mainScroll.post {
                if (activeContentKey == key) {
                    if (key == "home") lastHomeScrollY = restorePosition
                    mainScroll.scrollTo(0, restorePosition)
                }
            }
        }
    }

    private fun renderBottomNavigation(selected: NexusUi.NavigationTab) {
        bottomNavigation.setSelected(selected)
    }

    private fun showHome() {
        youRenderGeneration++
        if (!::mainScroll.isInitialized) return
        displayContent(homeContent, "home")
        renderBottomNavigation(NexusUi.NavigationTab.HOME)
    }

    private fun showSearch() {
        youRenderGeneration++
        if (!::mainScroll.isInitialized) return
        ensureSearchContent()
        displayContent(searchContent, "search")
        renderBottomNavigation(NexusUi.NavigationTab.SEARCH)
    }

    private fun showLibrary(
        title: String,
        tracks: List<CatalogTrack>,
        allowRemove: Boolean,
        onBack: () -> Unit = ::showHome
    ) {
        youRenderGeneration++
        val removeAction: ((CatalogTrack) -> Unit)? = if (allowRemove) ({ track ->
            when (title) {
                "Saved" -> libraryStore.remove(track)
                "Watch later" -> libraryStore.removeFromWatchLater(track)
                else -> libraryStore.removeFromPlaylist(track, title)
            }
            showLibrary(title, libraryStoreTracks(title), allowRemove, onBack)
        }) else null
        displayContent(
            LibraryView(
                context = this,
                title = title,
                tracks = tracks,
                onPlay = ::startResolvingTrack,
                onRemove = removeAction,
                onBack = onBack,
                onMore = { anchor, track -> showTrackMenu(anchor, track) }
            ),
            "library"
        )
        renderBottomNavigation(NexusUi.NavigationTab.HOME)
    }

    private fun libraryStoreTracks(title: String): List<CatalogTrack> = when (title) {
        "Saved" -> libraryStore.savedTracks()
        "History" -> libraryStore.recentTracks()
        "Watch later" -> libraryStore.watchLaterTracks()
        else -> libraryStore.playlistTracks(title)
    }

    private fun showPlaylists() {
        youRenderGeneration++
        val playlists = libraryStore.playlistNames().map { it to libraryStore.playlistTracks(it).size }
        displayContent(
            PlaylistHubView(
                context = this,
                watchLaterCount = libraryStore.watchLaterTracks().size,
                playlists = playlists,
                onOpen = ::showPlaylist,
                onCreate = ::createPlaylist,
                onBack = ::showHome
            ),
            "playlists"
        )
        renderBottomNavigation(NexusUi.NavigationTab.HOME)
    }

    private fun showPlaylist(name: String) {
        showLibrary(
            name,
            libraryStore.playlistTracks(name),
            allowRemove = true,
            onBack = ::showPlaylists
        )
    }

    private fun createPlaylist() = promptCreatePlaylist(null)

    private fun showBlend() {
        Toast.makeText(this, "Blend appears when a partner is connected.", Toast.LENGTH_SHORT).show()
    }

    private fun showYou() {
        if (!::mainScroll.isInitialized) return
        youRenderGeneration++
        (updatePanel.parent as? ViewGroup)?.removeView(updatePanel)
        val youContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(screenBackground)
        }
        youContent.addView(
            YouView(
                context = this,
                partnerStatus = "Not connected",
                roomStatus = "Open Rooms to connect",
                reduceEffects = experienceSettings.reduceEffects || experienceSettings.effectsShouldBeReduced(),
                hapticsEnabled = experienceSettings.hapticsEnabled,
                onReduceEffectsChanged = { experienceSettings.reduceEffects = it },
                onHapticsChanged = { experienceSettings.hapticsEnabled = it },
                onAbout = ::showAboutNexus
            ),
            LinearLayout.LayoutParams(-1, -2)
        )
        youContent.addView(updatePanel, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(22), dp(10), dp(22), dp(24))
        })
        displayContent(youContent, "you")
        renderBottomNavigation(NexusUi.NavigationTab.YOU)
    }

    private fun showAboutNexus() {
        AlertDialog.Builder(this)
            .setTitle("Nexus")
            .setMessage("Music discovery and listening rooms.\n\nOfficial project: github.com/som76377-alt/Nexus")
            .setPositiveButton("Close", null)
            .show()
    }

    private fun openRoomPage() {
        youRenderGeneration++
        val screen = roomScreen ?: ListeningRoomScreen(this).also { roomScreen = it }
        if (isActivityStarted) screen.onHostStart()
        displayContent(screen, "rooms")
        renderBottomNavigation(NexusUi.NavigationTab.ROOMS)
    }

    /**
     * Android 15+ enforces edge-to-edge for apps targeting API 35+.
     * Keep the background behind system bars while keeping interactive content inside them.
     */
    private fun applySystemBarInsets(root: LinearLayout) {
        root.setOnApplyWindowInsetsListener { view, insets ->
            val safeLeft: Int
            val safeTop: Int
            val safeRight: Int
            val safeBottom: Int
            var imeBottom = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val safeInsets = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
                safeLeft = safeInsets.left
                safeTop = safeInsets.top
                safeRight = safeInsets.right
                safeBottom = BottomLayoutGeometry.bottomInset(safeInsets.bottom, imeBottom)
            } else {
                safeLeft = insets.systemWindowInsetLeft
                safeTop = insets.systemWindowInsetTop
                safeRight = insets.systemWindowInsetRight
                safeBottom = insets.systemWindowInsetBottom
            }
            // The content root owns only the top/side safe area. The bottom coordinator
            // owns the one and only bottom system-bar offset.
            imeBottomInsetPx = imeBottom.coerceAtLeast(0)
            // Edge-to-edge keeps the window behind the IME. Reduce this content host's
            // actual child viewport to the keyboard's top edge instead of merely moving
            // the floating dock and letting the Rooms panel extend behind the keyboard.
            view.setPadding(safeLeft, safeTop, safeRight, imeBottomInsetPx)
            navigationBottomInsetPx = safeBottom
            navigationLeftInsetPx = safeLeft
            navigationRightInsetPx = safeRight
            val controlsParams = bottomControlsHost.layoutParams as? FrameLayout.LayoutParams
            if (controlsParams != null) {
                controlsParams.bottomMargin =
                    navigationBottomInsetPx + dp(NexusUi.Spacing.bottomControlsEdgeInset)
                bottomControlsHost.layoutParams = controlsParams
            }
            updateAdaptiveNavigationBounds(navigationLeftInsetPx, navigationRightInsetPx)
            updateMainScrollBottomPadding()
            insets
        }
        root.requestApplyInsets()
    }


    /** Checks the latest stable GitHub release every time Nexus is opened. */
    private fun checkForUpdates() {
        if (updateCheckJob?.isActive == true || downloadJob?.isActive == true) return

        pendingUpdate = null
        updatePanel.visibility = View.VISIBLE
        updateStatusText.text = "Checking for updates…"
        updateStatusText.setTextColor(secondaryText)
        updateButton.visibility = View.GONE
        updateProgressContainer.visibility = View.GONE

        updateCheckJob = activityScope.launch {
            try {
                when (val result = updateChecker.checkForUpdate(this@MainActivity)) {
                    is UpdateCheckResult.UnverifiedInstallation -> {
                        pendingUpdate = null
                        requiresCleanInstall = true
                        updateStatusText.text = result.message
                            ?: "Signing identity UNKNOWN · official update compatibility is not verified"
                        updateStatusText.setTextColor(Color.rgb(255, 190, 130))
                        updateButton.text = "Install official build"
                        updateButton.isEnabled = true
                        updateButton.visibility = View.VISIBLE
                    }

                    is UpdateCheckResult.UpToDate -> {
                        requiresCleanInstall = false
                        pendingUpdate = null
                        updateStatusText.text = "You're up to date · ${result.installedVersion}"
                        updateStatusText.setTextColor(accent)
                        updateButton.visibility = View.GONE
                        updatePanel.visibility = View.GONE
                    }

                    is UpdateCheckResult.Available -> {
                        requiresCleanInstall = false
                        pendingUpdate = result.update
                        updateStatusText.text = "Update available · ${result.update.versionName}"
                        updateStatusText.setTextColor(primaryText)
                        updateButton.text = "Download"
                        updateButton.isEnabled = true
                        updateButton.visibility = View.VISIBLE
                    }

                    is UpdateCheckResult.InstalledBuildAhead -> {
                        requiresCleanInstall = false
                        pendingUpdate = null
                        updateStatusText.text =
                            "Preview build · ${result.installedVersion} · latest public release ${result.latestReleaseVersion}"
                        updateStatusText.setTextColor(secondaryText)
                        updateButton.visibility = View.GONE
                        updatePanel.visibility = View.GONE
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                updateStatusText.text =
                    "Update check failed · Retry"
                updateStatusText.setTextColor(Color.rgb(255, 170, 120))
                updateButton.text = "Retry"
                updateButton.isEnabled = true
                updateButton.visibility = View.VISIBLE
            } finally {
                if (!isFinishing && !isDestroyed) updateCheckJob = null
            }
        }
    }

    private fun showCleanInstallInstructions() {
        AlertDialog.Builder(this)
            .setTitle("Install the official Nexus build")
            .setMessage(
                "This installation's signing identity is UNKNOWN to the updater; it is not verified against " +
                    "the official release certificate. Android may reject an in-place update. Open " +
                    "the official release page first; if Android refuses the update, back up anything " +
                    "important, then uninstall this copy and install the official build. Uninstalling " +
                    "can erase this device's saved anonymous room identity."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open official release") { _, _ ->
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/som76377-alt/Nexus/releases/latest")
                    )
                )
            }
            .show()
    }

    private fun installUpdate(update: NexusUpdate) {
        if (downloadJob?.isActive == true) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            updateStatusText.text = "Android needs permission to install Nexus updates."
            AlertDialog.Builder(this)
                .setTitle("Allow Nexus to install updates")
                .setMessage("Android needs you to allow installs from Nexus. This is a one-time Android setting.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")
                        )
                    )
                }
                .show()
            return
        }

        updateButton.isEnabled = false
        updateButton.text = "Downloading…"
        updateProgressContainer.visibility = View.VISIBLE
        updateProgressBar.isIndeterminate = false
        updateProgressBar.progress = 0
        updateProgressText.text = "Connecting to GitHub…"
        updateStatusText.text = "Downloading Nexus ${update.versionName}…"

        downloadJob = activityScope.launch {
            var installerOpened = false
            try {
                val cachedApk = withContext(Dispatchers.IO) {
                    runCatching {
                        updateChecker.findVerifiedCachedUpdate(this@MainActivity, update)
                    }.getOrNull()
                }
                val apk = cachedApk ?: updateChecker.downloadAndVerify(
                    this@MainActivity,
                    update
                ) { downloadedBytes, totalBytes ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            if (totalBytes > 0L) {
                                val percent = ((downloadedBytes * 100L) / totalBytes)
                                    .toInt().coerceIn(0, 100)
                                updateProgressBar.isIndeterminate = false
                                updateProgressBar.progress = percent
                                updateProgressText.text =
                                    "${formatBytes(downloadedBytes)} / ${formatBytes(totalBytes)} · $percent%"
                            } else {
                                updateProgressBar.isIndeterminate = true
                                updateProgressText.text =
                                    "${formatBytes(downloadedBytes)} downloaded"
                            }
                        }
                    }
                }

                updateProgressBar.isIndeterminate = false
                updateProgressBar.progress = 100
                updateProgressText.text = if (cachedApk != null) {
                    "Previously downloaded APK verified."
                } else {
                    "Download complete · APK integrity and signing verified."
                }
                updateStatusText.text = "Verified · opening Android installer…"
                updateButton.text = "Opening installer…"

                NexusUpdateInstaller.install(this@MainActivity, apk)
                installerOpened = true
                updateStatusText.text = "Android installer opened · approve the update to finish."
                updateButton.text = "Install again"
                Toast.makeText(
                    this@MainActivity,
                    "Approve the update in Android's installer to finish.",
                    Toast.LENGTH_LONG
                ).show()
            } catch (error: CancellationException) {
                throw error
            } catch (_: InstallPermissionRequiredException) {
                updateStatusText.text = "Allow installs from Nexus in Android settings, then retry."
                updateButton.text = "Download"
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Android install permission needed")
                    .setMessage("Allow Nexus to install updates in Android settings, then retry.")
                    .setPositiveButton("Open settings") { _, _ ->
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:$packageName")
                            )
                        )
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } catch (error: Exception) {
                updateStatusText.text = "Download failed · Retry"
                updateProgressText.text = "The update was not installed. Tap Retry to try again."
                updateButton.text = "Retry download"
                updateButton.visibility = View.VISIBLE
            } finally {
                if (!isFinishing && !isDestroyed) {
                    downloadJob = null
                    updateButton.isEnabled = true
                    if (installerOpened) {
                        updateButton.text = "Install again"
                        updateButton.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun buildPlayerPanel(): LinearLayout {
        val player = NexusUi.miniPlayer(
            context = this,
            onTogglePlayback = {
                if (::playPauseButton.isInitialized) NexusHaptics.confirm(playPauseButton, experienceSettings)
                playbackConnection?.togglePlayback()
            },
            onRewindTen = { playbackConnection?.seekTo((lastPlaybackSnapshot.positionMs - 10_000L).coerceAtLeast(0L)) },
            onForwardTen = { playbackConnection?.seekTo((lastPlaybackSnapshot.positionMs + 10_000L).coerceAtMost(lastPlaybackSnapshot.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)) },
            onPreviousTrack = { playbackConnection?.skipToPrevious() },
            onNextTrack = { playbackConnection?.skipToNext() },
            onAddToPlaylist = { showCurrentTrackPlaylistChooser() },
            onSeekStarted = {
                isSeeking = true
                pendingSeekPositionMs = null
            },
            onSeekChanged = { progress ->
                isSeeking = true
                val duration = lastPlaybackSnapshot.durationMs
                if (duration > 0L) {
                    elapsedLabel.text = formatPlayerTime(duration * progress.toLong() / playbackProgress.max)
                }
            },
            onSeekFinished = { progress ->
                val duration = lastPlaybackSnapshot.durationMs
                if (duration > 0L) {
                    val target = duration * progress.toLong() / playbackProgress.max
                    pendingSeekPositionMs = target
                    elapsedLabel.text = formatPlayerTime(target)
                    NexusHaptics.seekStep(playbackProgress, experienceSettings)
                    playbackConnection?.seekTo(target)
                }
                isSeeking = false
            }
        )
        player.container.setOnClickListener {
            val nowPlaying = ensureNowPlayingView()
            nowPlaying.setArtwork(lastPlaybackSnapshot.artworkUrl)
            nowPlaying.render(lastPlaybackSnapshot)
            nowPlaying.visibility = View.VISIBLE
        }
        if (BuildConfig.DEBUG) {
            player.container.setOnLongClickListener {
                startActivity(
                    Intent().setClassName(
                        packageName,
                        "com.nexus.music.diagnostics.PlaybackRecoveryDiagnosticsActivity"
                    )
                )
                true
            }
        }
        playbackProgress = player.progress
        playerArtwork = player.artwork
        playerTitle = player.title
        playerSubtitle = player.subtitle
        playPauseButton = player.playPause
        playerRetryButton = player.retry
        playerRetryButton.setOnClickListener { PlaybackService.retryPlaybackRecovery() }
        playlistButton = player.playlist
        elapsedLabel = player.elapsed
        durationLabel = player.duration
        return player.container
    }

        private lateinit var playlistButton: ImageButton
    private lateinit var elapsedLabel: TextView
    private lateinit var durationLabel: TextView

    private fun showCurrentTrackPlaylistChooser() {
        val snapshot = lastPlaybackSnapshot
        if (snapshot.sourceId.isBlank() || snapshot.title.isBlank()) return
        val track = CatalogTrack(
            url = snapshot.sourceId,
            title = snapshot.title,
            artist = snapshot.artist.takeIf(String::isNotBlank),
            thumbnailUrl = snapshot.artworkUrl,
            durationSeconds = snapshot.durationMs.takeIf { it > 0L }?.div(1000L),
            viewCount = null
        )
        NexusHaptics.confirm(playlistButton, experienceSettings)
        showPlaylistChooser(track)
    }

    private fun formatPlayerTime(ms: Long): String {
        val total=(ms.coerceAtLeast(0L)/1000L)
        return if(total>=3600) String.format(java.util.Locale.ROOT,"%d:%02d:%02d",total/3600,(total%3600)/60,total%60)
        else String.format(java.util.Locale.ROOT,"%d:%02d",total/60,total%60)
    }

    private fun connectPlaybackService() {
        activityScope.launch {
            PlaybackService.recoveryStatus().collect {
                updatePlaybackUi(lastPlaybackSnapshot)
            }
        }
        playbackConnection = PlaybackConnection(
            context = this,
            onReady = {
                updatePlaybackUi(playbackConnection?.snapshot() ?: PlaybackSnapshot(connected = false))
            },
            onStateChanged = ::updatePlaybackUi,
            onError = {
                playerSubtitle.text = "Playback unavailable"
                Toast.makeText(this, "Playback could not start. Please retry.", Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun updatePlaybackUi(snapshot: PlaybackSnapshot) {
        lastPlaybackSnapshot = snapshot
        val recovery = PlaybackService.recoveryStatus().value
        if (::playerRetryButton.isInitialized) {
            val retryAvailable = recovery?.canRetry == true
            playerRetryButton.visibility = if (retryAvailable) View.VISIBLE else View.GONE
            playerRetryButton.isEnabled = retryAvailable
            playPauseButton.visibility = if (retryAvailable) View.GONE else View.VISIBLE
        }
        if (::miniPlayerContainer.isInitialized) {
            miniPlayerContainer.visibility =
                if (shouldShowMiniPlayer(snapshot, recoveryPending = recovery != null)) View.VISIBLE else View.GONE
        }
        if (::nowPlayingView.isInitialized) {
            nowPlayingView.setArtwork(snapshot.artworkUrl)
            if (nowPlayingView.visibility == View.VISIBLE) nowPlayingView.render(snapshot)
        }
        scheduleProgressTicker(snapshot)
        if (::elapsedLabel.isInitialized) {
            val pending = pendingSeekPositionMs
            if (isSeeking) {
                // Keep the user's scrub preview visible even if the finger pauses mid-drag.
            } else if (pending != null && kotlin.math.abs(snapshot.positionMs - pending) > 1_500L) {
                elapsedLabel.text = formatPlayerTime(pending)
            } else {
                pendingSeekPositionMs = null
                elapsedLabel.text = formatPlayerTime(snapshot.positionMs)
            }
        }
        if (::durationLabel.isInitialized) durationLabel.text = formatPlayerTime(snapshot.durationMs)

        if (!snapshot.connected) {
            playerSubtitle.text = "Connecting to playback service…"
            playPauseButton.isEnabled = false
            return
        }

        if (snapshot.title.isNotBlank()) {
            playerTitle.text = snapshot.title
            playerSubtitle.text = recovery?.message ?: when (snapshot.playbackState) {
                Player.STATE_BUFFERING -> "Loading audio…"
                Player.STATE_READY -> if (snapshot.playWhenReady) {
                    "Playing" + snapshot.artist.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                } else {
                    "Paused" + snapshot.artist.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                }
                Player.STATE_ENDED -> "Finished"
                else -> snapshot.artist.ifBlank { "Ready" }
            }
            playPauseButton.isEnabled = true
        } else {
            playerSubtitle.text = "Ready · choose a result to listen"
            playPauseButton.isEnabled = false
        }

        NexusUi.setPlaying(this, playPauseButton, snapshot.playWhenReady)
        if (!isSeeking) {
            playbackProgress.isEnabled = snapshot.durationMs > 0L
            playbackProgress.progress = if (snapshot.durationMs > 0L) {
                ((snapshot.positionMs.toDouble() / snapshot.durationMs.toDouble()) * playbackProgress.max)
                    .toInt().coerceIn(0, playbackProgress.max)
            } else 0
        }
    }

    private fun selectScope(scope: YoutubeSearchScope) {
        if (selectedScope == scope) return
        selectedScope = scope
        searchPanel.setSelectedScope(scope)
        if (searchPanel.queryInput.text.toString().isNotBlank()) performSearch()
    }

    private fun openDiscoveryCategory(bucket: HomeDiscoveryCategory) {
        ensureSearchContent()
        selectedScope = bucket.scope
        searchPanel.setSelectedScope(bucket.scope)
        searchPanel.queryInput.setText(bucket.query)
        searchPanel.queryInput.setSelection(searchPanel.queryInput.text.length)
        showSearch()
        performSearch()
    }

    private fun performSearch() {
        val query = searchPanel.queryInput.text.toString().trim()
        if (query.isEmpty()) {
            audioPrefetch.cancelSpeculation()
            searchGeneration++
            searchJob?.cancel()
            searchJob = null
            searchSessionManager?.cancelActive()
            activeSearchSession = null
            searchLoadMoreJob?.cancel()
            searchLoadMoreJob = null
            searchPanel.queryInput.error = null
            searchPanel.statusText.text = ""
            searchPanel.statusText.visibility = View.GONE
            searchPanel.statusText.setOnClickListener(null)
            lastSearchResults = emptyList()
            searchPanel.resultsContainer.removeAllViews()
            return
        }

        // Cancel the previous session before starting a new query or scope.
        searchJob?.cancel()
        searchSessionManager?.cancelActive()
        searchLoadMoreJob?.cancel()
        searchLoadMoreJob = null
        activeSearchSession = null
        audioPrefetch.cancelSpeculation()
        searchPanel.queryInput.error = null
        val requestGeneration = ++searchGeneration
        val requestScope = selectedScope
        val cacheKey = "${requestScope.name}:${query.lowercase()}"
        val cachedResults = searchResultCache[cacheKey]
        searchPanel.statusText.setOnClickListener(null)
        if (cachedResults != null) {
            lastSearchResults = cachedResults
            renderSearchResults()
            searchPanel.statusText.text = "Refreshing saved results…"
            searchPanel.statusText.visibility = View.VISIBLE
        } else {
            lastSearchResults = emptyList()
            searchPanel.statusText.text = "Searching…"
            searchPanel.statusText.visibility = View.VISIBLE
            searchPanel.resultsContainer.removeAllViews()
        }

        val trace = NexusPerformance.begin(
            "catalog_search", foreground = isActivityStarted,
            detail = "generation=" + requestGeneration + " scope=" + requestScope +
                " query_length=" + query.length
        )
        searchSessionManager = searchSessions(requestScope)
        val session = searchSessionManager!!.start(query, requestScope)
        activeSearchSession = session
        searchJob = activityScope.launch {
            var traceFinished = false
            var prefetched = false
            try {
                session.state.collect { snapshot ->
                    if (requestGeneration != searchGeneration) return@collect

                    if (snapshot.items.isNotEmpty()) {
                        if (searchResultCache.size >= 24 && cacheKey !in searchResultCache) {
                            searchResultCache.remove(searchResultCache.keys.first())
                        }
                        searchResultCache[cacheKey] = snapshot.items
                        lastSearchResults = snapshot.items
                        renderSearchResults()
                    } else if (cachedResults != null) {
                        // Keep the last useful result set visible while sources are refreshing.
                        lastSearchResults = cachedResults
                    } else {
                        lastSearchResults = emptyList()
                    }

                    when {
                        snapshot.isLoadingFirstPage -> {
                            searchPanel.statusText.text =
                                if (cachedResults != null) "Refreshing saved results…" else "Searching…"
                            searchPanel.statusText.visibility = View.VISIBLE
                            searchPanel.statusText.setOnClickListener(null)
                        }
                        snapshot.allSourcesFailed -> {
                            searchPanel.statusText.text = if (cachedResults != null) {
                                "Refresh unavailable · Showing saved results · Retry"
                            } else {
                                "Search unavailable · Retry"
                            }
                            searchPanel.statusText.visibility = View.VISIBLE
                            searchPanel.statusText.setOnClickListener { performSearch() }
                        }
                        snapshot.items.isEmpty() && cachedResults != null -> {
                            searchPanel.statusText.text = "Showing saved results"
                            searchPanel.statusText.visibility = View.VISIBLE
                            searchPanel.statusText.setOnClickListener(null)
                        }
                        snapshot.items.isEmpty() -> {
                            searchPanel.statusText.text = "No results"
                            searchPanel.statusText.visibility = View.VISIBLE
                            searchPanel.statusText.setOnClickListener(null)
                        }
                        snapshot.isLoadingMore -> {
                            searchPanel.statusText.text = "Finding more results…"
                            searchPanel.statusText.visibility = View.VISIBLE
                            searchPanel.statusText.setOnClickListener(null)
                        }
                        else -> {
                            searchPanel.statusText.text = ""
                            searchPanel.statusText.visibility = View.GONE
                            searchPanel.statusText.setOnClickListener(null)
                        }
                    }

                    if (!snapshot.isLoadingFirstPage && !traceFinished) {
                        NexusPerformance.finish(trace, "result_count=" + snapshot.items.size)
                        traceFinished = true
                        if (snapshot.items.isNotEmpty() && !prefetched) {
                            prefetched = true
                            prefetchRecommendationAudio(snapshot.items.take(1))
                        }
                    }
                }
            } catch (error: CancellationException) {
                if (!traceFinished) NexusPerformance.finish(trace, "cancelled")
                throw error
            } catch (error: Exception) {
                if (!traceFinished) {
                    NexusPerformance.finish(trace, "error=" + error.javaClass.simpleName)
                }
                if (requestGeneration == searchGeneration) {
                    searchPanel.statusText.text = if (cachedResults != null) {
                        "Refresh unavailable · Showing saved results · Retry"
                    } else {
                        "Search unavailable · Retry"
                    }
                    searchPanel.statusText.visibility = View.VISIBLE
                    searchPanel.statusText.setOnClickListener { performSearch() }
                }
            } finally {
                if (requestGeneration == searchGeneration && !isDestroyed) {
                    if (!traceFinished) NexusPerformance.finish(trace, "ended")
                    searchJob = null
                }
            }
        }
    }

    private fun loadHomeShelves(reroll: Boolean = false) {
        recommendationsJob?.cancel()
        audioPrefetch.cancelSpeculation()

        val generation = ++recommendationsGeneration
        if (reroll) {
            homeShelfSpecs = createNextHomeShelfPlan()
            homeCache.writePlan(homeShelfSpecs)
            homeDiscoveryExcludedIds = recommendationHistory.shownIds() + displayedRecommendationIds
        } else if (homeShelfSpecs.isEmpty()) {
            homeShelfSpecs = homeCache.readPlan().ifEmpty {
                createNextHomeShelfPlan().also(homeCache::writePlan)
            }
        }
        nextHomeShelfIndex = minOf(HomeDiscoveryEngine.PAGE_SIZE, homeShelfSpecs.size)
        homePageLoading = false
        homeSnapshots.clear()
        lastHomeBucketIds = homeShelfSpecs.map { it.id }
        if (homeShelfSpecs.isEmpty()) {
            renderRecommendationLoading()
            recommendationStatusText?.apply {
                text = "Discovery catalogue unavailable"
                visibility = View.VISIBLE
            }
            return
        }
        renderSavedHomeImmediately()
        loadHomeDiscoveryPage(
            page = homeShelfSpecs.take(nextHomeShelfIndex),
            generation = generation,
            excludedIds = homeDiscoveryExcludedIds,
            initialPage = true
        )
    }

    private fun createNextHomeShelfPlan(): List<HomeShelfSpec> {
        val groups = discoveryShelves.map { shelf ->
            HomeDiscoveryGroup(
                title = shelf.title,
                categories = shelf.buckets.map { bucket ->
                    HomeDiscoveryCategory(bucket.id, bucket.label, bucket.query, bucket.scope)
                },
                id = shelf.id
            )
        }
        return HomeDiscoveryEngine.createInitialPlan(
            groups = groups,
            recentTracks = libraryStore.recentTracks(),
            savedTracks = libraryStore.savedTracks(),
            memory = homeDiscoveryMemory.snapshot(),
            seed = Random.nextLong()
        )
    }

    /** Paint the last complete Home snapshot before any provider or database refresh starts. */
    private fun renderSavedHomeImmediately() {
        val memory = homeDiscoveryMemory.snapshot()
        val forYou = runCatching { homeCache.read("for-you")?.pool.orEmpty() }
            .getOrDefault(emptyList())
            .filter { track ->
                val identity = TrackMetadataNormalizer.identityKey(track.title, track.artist, track.uploader, track.url)
                track.url !in memory.dismissedTrackUrls &&
                    identity !in memory.dismissedTrackIdentityKeys &&
                    normalizeArtistName(track.artist) !in memory.dislikedArtists
            }
        val savedShelves = homeShelfSpecs.take(nextHomeShelfIndex).mapNotNull { spec ->
            val snapshot = runCatching { homeCache.read(spec.id) }.getOrNull()
                ?: recommendationCache.get(spec.id)?.let { tracks ->
                    HomeShelfSnapshot(0L, tracks, tracks.take(HOME_SHELF_VISIBLE_LIMIT), emptyList())
                }
            val tracks = snapshot?.displayedTracks?.takeIf { it.isNotEmpty() } ?: snapshot?.pool.orEmpty()
            tracks.takeIf { it.isNotEmpty() }?.let { spec.title to it }
        }
        lastForYouResult = forYou
        val previousExcludedIds = homeDiscoveryExcludedIds
        renderRecommendationTiles(forYou, savedShelves)
        // Painting the saved Home must not mark its own tracks as excluded from this render.
        homeDiscoveryExcludedIds = previousExcludedIds
        recommendationStatusText?.visibility = View.GONE
    }

    /** Load another real set of query shelves only when the user scrolls near Home's end. */
    private fun loadMoreHomeShelves() {
        if (activeContentKey != "home" || homePageLoading || recommendationsJob?.isActive == true ||
            isFinishing || isDestroyed || nextHomeShelfIndex >= homeShelfSpecs.size
        ) return
        val page = homeShelfSpecs.drop(nextHomeShelfIndex).take(HomeDiscoveryEngine.PAGE_SIZE)
        if (page.isEmpty()) return
        nextHomeShelfIndex += page.size
        homePageLoading = true
        recommendationStatusText?.apply {
            text = "Finding more music…"
            visibility = View.VISIBLE
        }
        loadHomeDiscoveryPage(
            page = page,
            generation = recommendationsGeneration,
            excludedIds = homeDiscoveryExcludedIds,
            initialPage = false
        )
    }

    private fun loadHomeDiscoveryPage(
        page: List<HomeShelfSpec>,
        generation: Long,
        excludedIds: Set<String>,
        initialPage: Boolean
    ) {
        homePageLoading = true
        val startedAt = SystemClock.elapsedRealtime()
        val trace = NexusPerformance.begin(
            "home_discovery_page",
            isActivityStarted,
            "generation=$generation page_size=${page.size} initial=$initialPage"
        )
        recommendationsJob = activityScope.launch {
            var discoveryTimedOut = false
            var hasRenderedFeed = false
            var forYouBuildStarted = false
            try {
                val catalog = withContext(Dispatchers.IO) { repository }
                val (tasteTracks, recentTracks, savedTracks) = withContext(Dispatchers.IO) {
                    Triple(
                        (libraryStore.recentTracks().take(60) + libraryStore.savedTracks().take(60)).distinctBy { it.url },
                        libraryStore.recentTracks(),
                        libraryStore.savedTracks()
                    )
                }
                if (initialPage) {
                    lastForYouResult = withContext(Dispatchers.IO) {
                        val cached = runCatching { homeCache.read("for-you")?.pool.orEmpty() }.getOrDefault(emptyList())
                        val memory = homeDiscoveryMemory.snapshot()
                        val alreadyOwned = (recentTracks + savedTracks).mapTo(hashSetOf()) {
                            TrackMetadataNormalizer.identityKey(it.title, it.artist, it.uploader, it.url)
                        }
                        cached.filter { track ->
                            val identity = TrackMetadataNormalizer.identityKey(track.title, track.artist, track.uploader, track.url)
                            track.url !in memory.dismissedTrackUrls &&
                                identity !in memory.dismissedTrackIdentityKeys &&
                                identity !in alreadyOwned &&
                                normalizeArtistName(track.artist) !in memory.dislikedArtists
                        }.distinctBy { TrackMetadataNormalizer.identityKey(it.title, it.artist, it.uploader, it.url) }
                    }
                }
                val cachedById = withContext(Dispatchers.IO) {
                    page.mapNotNull { spec ->
                        val snapshot = runCatching { homeCache.read(spec.id) }.getOrNull()
                        val fallback = recommendationCache.get(spec.id)
                        val pool = snapshot?.pool?.takeIf { it.isNotEmpty() } ?: fallback
                        pool?.takeIf { it.isNotEmpty() }?.let { spec.id to it }
                    }.toMap()
                }
                cachedById.forEach { (id, tracks) ->
                    val spec = page.firstOrNull { it.id == id } ?: return@forEach
                    val previous = runCatching { homeCache.read(id) }.getOrNull()
                    if (previous != null) homeSnapshots[id] = previous
                    else homeSnapshots[id] = HomeShelfSnapshot(
                        fetchedAtEpochMs = 0L,
                        pool = tracks,
                        displayedTracks = tracks.take(HOME_SHELF_VISIBLE_LIMIT),
                        history = emptyList()
                    )
                }

                val renderedShelfIds = mutableSetOf<String>()

                fun appendHomeShelves(specs: List<HomeShelfSpec>) {
                    if (generation != recommendationsGeneration || isFinishing || isDestroyed) return
                    val memory = homeDiscoveryMemory.snapshot()
                    val appendedTracks = mutableListOf<CatalogTrack>()
                    specs.forEach { spec ->
                        if (spec.id in renderedShelfIds) return@forEach
                        val pool = homeSnapshots[spec.id]?.pool ?: cachedById[spec.id].orEmpty()
                        val tracks = HomeDiscoveryEngine.rankTracks(
                            tracks = pool,
                            memory = memory,
                            recentTracks = recentTracks,
                            savedTracks = savedTracks,
                            seed = generation xor spec.id.hashCode().toLong()
                        ).filterNot { it.url in excludedIds }
                            .distinctBy { it.url }
                            .take(HOME_POOL_LIMIT)
                        if (tracks.isNotEmpty()) {
                            addRecommendationShelf(spec.title, tracks)
                            renderedShelfIds += spec.id
                            appendedTracks += tracks.take(HOME_SHELF_VISIBLE_LIMIT)
                        }
                    }
                    rememberDisplayedRecommendations(appendedTracks)
                }

                fun renderLoadedFeed() {
                    if (generation != recommendationsGeneration || isFinishing || isDestroyed) return
                    val loadedSpecs = homeShelfSpecs.take(nextHomeShelfIndex)
                    val discoveryMemory = homeDiscoveryMemory.snapshot()
                    val bucketResults = loadedSpecs.associate { spec ->
                        val snapshot = homeSnapshots[spec.id]
                        val pool = snapshot?.pool ?: cachedById[spec.id] ?: emptyList()
                        spec.id to HomeDiscoveryEngine.rankTracks(
                            tracks = pool,
                            memory = discoveryMemory,
                            recentTracks = recentTracks,
                            savedTracks = savedTracks,
                            seed = generation xor spec.id.hashCode().toLong()
                        ).take(HOME_POOL_LIMIT)
                    }
                    val shelves = loadedSpecs.map { spec ->
                        DiscoveryShelf(
                            spec.id,
                            spec.title,
                            listOf(DiscoveryBucket(spec.id, spec.title, spec.query, spec.scope))
                        )
                    }
                    if (initialPage) {
                        // Render cached For You and other shelves immediately; discovery work
                        // runs independently and can never hold the first Home frame.
                        renderedShelfIds += renderDiscoveryResults(
                            shelves, bucketResults, generation, lastForYouResult, excludedIds, emptyMap()
                        )
                        if (!forYouBuildStarted) {
                            forYouBuildStarted = true
                            // This job is a child of the current Home load. Reroll cancels
                            // the parent job and therefore this recommendation work as well.
                            launch {
                                try {
                                    var latestPartial = lastForYouResult
                                    var publishedNewPartial = false
                                    var lastDiagnostic = "Seeds: pending · Results: 0 · Timeouts: 0 · Filtered: 0"
                                    val timedResult = withTimeoutOrNull(FOR_YOU_OVERALL_TIMEOUT_MS) {
                                        buildForYouRecommendations(
                                            catalog, recentTracks, savedTracks, generation
                                        ) { partial, status, diagnostic ->
                                            lastDiagnostic = diagnostic
                                            updateForYouStatus(status, diagnostic)
                                            if (generation == recommendationsGeneration &&
                                                !isFinishing && !isDestroyed && partial.isNotEmpty()
                                            ) {
                                                latestPartial = partial.map { it.track }
                                                publishedNewPartial = true
                                                lastForYouResult = latestPartial
                                                recommendationReasons = partial.associate {
                                                    it.track.url to it.reason
                                                }
                                                replacePickedForYouShelf(latestPartial, generation)
                                            }
                                        }
                                    }
                                    val fresh = timedResult.orEmpty()
                                    if (generation != recommendationsGeneration || isFinishing || isDestroyed) {
                                        return@launch
                                    }
                                    if (timedResult == null) lastDiagnostic += " · Overall timeout: 30s"
                                    val resolved = ForYouResultPolicy.keepCachedWhenEmpty(
                                        latestPartial, fresh.map { it.track }
                                    )
                                    if (resolved.isNotEmpty()) {
                                        lastForYouResult = resolved
                                        if (fresh.isNotEmpty()) {
                                            recommendationReasons = fresh.associate {
                                                it.track.url to it.reason
                                            }
                                        }
                                        withContext(Dispatchers.IO) {
                                            val previous = runCatching { homeCache.read("for-you") }.getOrNull()
                                            homeCache.write(
                                                "for-you",
                                                refreshedHomeShelfSnapshot(
                                                    previous, System.currentTimeMillis(), resolved,
                                                    HOME_POOL_LIMIT, HOME_SHELF_VISIBLE_LIMIT, HOME_HISTORY_LIMIT
                                                )
                                            )
                                        }
                                        replacePickedForYouShelf(resolved, generation)
                                        val finalStatus = when {
                                            timedResult == null && publishedNewPartial -> "Showing partial picks · refresh timed out"
                                            timedResult == null -> "Refresh timed out · saved row retained"
                                            fresh.isEmpty() -> "No new songs found · saved row retained"
                                            else -> "Picked for you updated"
                                        }
                                        updateForYouStatus(finalStatus, lastDiagnostic)
                                    } else {
                                        updateForYouStatus("No songs found yet", lastDiagnostic + " · saved row retained")
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Throwable) {
                                    android.util.Log.w("NexusRecommendations", "For You refresh failed", error)
                                    updateForYouStatus(
                                        "Could not find songs for you",
                                        "Refresh failed: ${error.javaClass.simpleName} · saved row retained"
                                    )
                                }
                            }
                        }
                    } else {
                        appendHomeShelves(page)
                    }
                    hasRenderedFeed = lastForYouResult.isNotEmpty() || bucketResults.values.any { it.isNotEmpty() }
                }

                if (initialPage || cachedById.isNotEmpty()) renderLoadedFeed()
                val now = System.currentTimeMillis()
                val stale = page.filter { spec ->
                    val cached = homeSnapshots[spec.id]
                    cached == null || cached.pool.isEmpty() ||
                        now - cached.fetchedAtEpochMs >= HOME_CACHE_TTL_MS
                }
                if (stale.isNotEmpty()) {
                    val semaphore = Semaphore(3)
                    val byId = stale.associateBy { it.id }
                    HomeShelfRefreshRunner(HOME_SHELF_TIMEOUT_MS).run(
                        shelves = stale,
                        fetch = { spec, timeoutMs ->
                            semaphore.withPermit {
                                val fetched = catalog.searchWithPriority(
                                    spec.query,
                                    spec.scope,
                                    ExtractorWorkPriority.BACKGROUND,
                                    operationTimeoutMs = timeoutMs
                                )
                                HomeDiscoveryEngine.rankTracks(
                                    tracks = filterHomeCandidates(
                                        fetched,
                                        DiscoveryBucket(spec.id, spec.title, spec.query, spec.scope)
                                    ),
                                    memory = homeDiscoveryMemory.snapshot(),
                                    recentTracks = recentTracks,
                                    savedTracks = savedTracks,
                                    seed = generation xor spec.id.hashCode().toLong()
                                ).distinctBy { it.url }.take(HOME_POOL_LIMIT)
                            }
                        },
                        onResult = { spec, tracks ->
                            if (generation == recommendationsGeneration && !isFinishing && !isDestroyed) {
                                val snapshot = refreshedHomeShelfSnapshot(
                                    previous = homeSnapshots[spec.id],
                                    fetchedAtEpochMs = System.currentTimeMillis(),
                                    tracks = tracks,
                                    poolLimit = HOME_POOL_LIMIT,
                                    visibleLimit = HOME_SHELF_VISIBLE_LIMIT,
                                    historyLimit = HOME_HISTORY_LIMIT
                                )
                                homeSnapshots[spec.id] = snapshot
                                // Persist each completed shelf, but do not rebuild the feed
                                // for every parallel callback. Cached content stays visually
                                // stable for this session; new results are used next session.
                                withContext(Dispatchers.IO) {
                                    recommendationCache.put(spec.id, snapshot.pool)
                                    homeCache.write(spec.id, snapshot)
                                }
                            }
                        },
                        onFailure = { spec, _ ->
                            if (generation == recommendationsGeneration) discoveryTimedOut = true
                        }
                    )
                }
                if (generation != recommendationsGeneration || isFinishing || isDestroyed) return@launch
                if (!hasRenderedFeed) {
                    renderLoadedFeed()
                    recommendationStatusText?.apply {
                        text = if (discoveryTimedOut) "No response · scroll to retry" else "No results in this page"
                        visibility = View.VISIBLE
                    }
                } else {
                    // If only some shelves had a cache, append the uncached results once
                    // after the page finishes. Never replace cached rows that are already visible.
                    // Cached rows already on screen are skipped by renderedShelfIds. Append
                    // every other shelf, including fresh results from partially cached later pages.
                    appendHomeShelves(page)
                    recommendationStatusText?.apply {
                        text = if (discoveryTimedOut) "Showing available results" else
                            if (nextHomeShelfIndex < homeShelfSpecs.size) "Scroll for more discoveries" else "Discovery pool refreshed"
                        visibility = View.VISIBLE
                    }
                }
                // Keep this session's saved shelf plan stable. New categories are selected
                // only by an explicit Reroll (or a future-session plan preparation).
                if (BuildConfig.DEBUG) {
                    android.util.Log.d(
                        "NexusPerformance",
                        "home_discovery_page_ms=${SystemClock.elapsedRealtime() - startedAt} fetched=${page.size} timed_out=$discoveryTimedOut"
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (generation == recommendationsGeneration && !isFinishing && !isDestroyed) {
                    recommendationStatusText?.apply {
                        text = "Could not refresh · Tap Reroll"
                        visibility = View.VISIBLE
                    }
                }
            } finally {
                NexusPerformance.finish(trace)
                if (generation == recommendationsGeneration && !isDestroyed) {
                    homePageLoading = false
                    recommendationsJob = null
                    if (activeContentKey == "home" && searchJob?.isActive != true && playbackResolutionJob?.isActive != true) {
                        prefetchRecommendationAudio(homeSnapshots.values.flatMap { it.pool }.distinctBy { it.url }.take(1))
                    }
                }
            }
        }
    }

    private suspend fun buildForYouRecommendations(
        catalog: YoutubeCatalogRepository,
        recentTracks: List<CatalogTrack>,
        savedTracks: List<CatalogTrack>,
        generation: Long,
        onProgress: (List<RankedForYouTrack>, String, String) -> Unit = { _, _, _ -> }
    ): List<RankedForYouTrack> {
        val signals = ListeningSignalReader.recent(this)
        if (generation != recommendationsGeneration) return emptyList()
        fun seedValue(track: CatalogTrack): Int {
            val matching = signals.filter { it.trackUrl == track.url }
            return matching.sumOf { event ->
                when {
                    event.eventType == "PLAYBACK" && event.isNegative -> -5
                    event.eventType == "PLAYBACK" && event.isPositive && event.replayIndex > 1 -> 8
                    event.eventType == "PLAYBACK" && event.isPositive -> 5
                    event.eventType == "SAVE" || event.eventType == "PLAYLIST_ADD" -> 6
                    else -> 0
                }
            }
        }
        val bestRecentSeeds = recentTracks.sortedByDescending(::seedValue).take(2)
        val bestSavedSeeds = savedTracks.sortedByDescending(::seedValue).take(2)
        val seeds = (bestRecentSeeds + bestSavedSeeds).distinctBy { it.url }.take(4)
        var rawResults = 0
        var timeouts = 0
        var filteredOut = 0
        var preempted = 0
        fun publishProgress(status: String, ranked: List<RankedForYouTrack> = emptyList()) {
            val diagnostic = "Seeds: ${seeds.size} · Results: $rawResults · Timeouts: $timeouts · Filtered: $filteredOut · Playback preemptions: $preempted"
            onProgress(ranked, status, diagnostic)
        }
        publishProgress("Finding songs for you...")
        if (seeds.isEmpty()) {
            publishProgress("No listening seeds yet")
            return emptyList()
        }

        val candidateGroups = mutableListOf<List<CatalogTrack>>()
        val bucket = DiscoveryBucket("for-you", "Picked for you", "music", YoutubeSearchScope.MUSIC_SONGS)

        fun rankCollectedCandidates(): List<RankedForYouTrack> {
            val interleaved = buildList {
                var index = 0
                while (candidateGroups.any { index < it.size }) {
                    candidateGroups.forEach { group -> group.getOrNull(index)?.let(::add) }
                    index++
                }
            }
            val heardUrls = signals.asSequence()
                .filter { it.eventType == "PLAYBACK" }
                .mapTo(mutableSetOf()) { it.trackUrl }
            heardUrls += recentTracks.map { it.url }
            heardUrls += savedTracks.map { it.url }
            val savedIdentityKeys = savedTracks.mapTo(hashSetOf()) {
                TrackMetadataNormalizer.identityKey(it.title, it.artist, it.uploader, it.url)
            }
            val memory = homeDiscoveryMemory.snapshot()
            return RecommendationRanker.rank(
                candidates = interleaved,
                signals = signals,
                recentSeedArtists = bestRecentSeeds.mapNotNull { it.artist }.toSet(),
                savedSeedArtists = bestSavedSeeds.mapNotNull { it.artist }.toSet(),
                heardTrackUrls = heardUrls,
                dismissedTrackUrls = memory.dismissedTrackUrls,
                blockedArtists = memory.dislikedArtists,
                dismissedTrackIdentityKeys = memory.dismissedTrackIdentityKeys,
                savedTrackIdentityKeys = savedIdentityKeys,
                limit = 20,
                maxPerCreator = 2
            )
        }

        fun publishPartial() {
            if (generation == recommendationsGeneration) {
                val partial = rankCollectedCandidates()
                publishProgress(
                    if (partial.isEmpty()) "Finding songs for you..." else "Found ${partial.size} songs for you",
                    partial
                )
            }
        }

        for (seed in seeds) {
            if (generation != recommendationsGeneration) break
            val related = try {
                // ExtractorRuntime starts this deadline only after the NewPipe lease is acquired.
                NexusCatalog.relatedTracks(this@MainActivity, seed.url, FOR_YOU_REQUEST_TIMEOUT_MS)
            } catch (_: ExtractorWorkPreemptedException) {
                preempted++
                emptyList()
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                timeouts++
                emptyList()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            rawResults += related.size
            val accepted = filterHomeCandidates(related, bucket)
            filteredOut += (related.size - accepted.size).coerceAtLeast(0)
            candidateGroups += accepted
            publishPartial()
        }

        if (BuildConfig.LASTFM_API_KEY.isNotBlank() && generation == recommendationsGeneration) {
            val similar = try {
                withTimeoutOrNull(FOR_YOU_LASTFM_TIMEOUT_MS) {
                    LastFmSimilarTrackSource(BuildConfig.LASTFM_API_KEY)
                        .similarTracks(seeds, limit = 8)
                }.orEmpty()
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                timeouts++
                emptyList()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            for (item in similar.take(4)) {
                if (generation != recommendationsGeneration) break
                val found = try {
                    catalog.searchWithPriority(
                        "${item.artist} ${item.title} official audio",
                        YoutubeSearchScope.MUSIC_SONGS,
                        ExtractorWorkPriority.RECOMMENDATION,
                        operationTimeoutMs = FOR_YOU_REQUEST_TIMEOUT_MS
                    )
                } catch (_: ExtractorWorkPreemptedException) {
                    preempted++
                    emptyList()
                } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                    timeouts++
                    emptyList()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
                rawResults += found.size
                val accepted = filterHomeCandidates(found, bucket)
                filteredOut += (found.size - accepted.size).coerceAtLeast(0)
                candidateGroups += accepted
                publishPartial()
            }
        }
        if (generation != recommendationsGeneration) return emptyList()
        return rankCollectedCandidates()
    }

    private fun appendDynamicArtistShelves(
        sourcePage: List<HomeShelfSpec>,
        recentTracks: List<CatalogTrack>,
        savedTracks: List<CatalogTrack>
    ) {
        val sourceIds = sourcePage.mapTo(hashSetOf()) { it.id }
        val sourceTracks = sourcePage.flatMap { homeSnapshots[it.id]?.pool.orEmpty() }
        val knownTracks = recentTracks + savedTracks +
            homeSnapshots.filterKeys { it !in sourceIds }.values.flatMap { it.pool }
        val added = HomeDiscoveryEngine.expandFromResults(
            results = sourceTracks,
            knownArtists = knownTracks.mapNotNull { it.artist }.toSet(),
            existingShelfIds = homeShelfSpecs.mapTo(hashSetOf()) { it.id },
            memory = homeDiscoveryMemory.snapshot(),
            currentShelfCount = homeShelfSpecs.size,
            seed = sourcePage.fold(recommendationsGeneration) { seed, spec ->
                seed xor spec.id.hashCode().toLong()
            }
        )
        if (added.isNotEmpty()) homeShelfSpecs = homeShelfSpecs + added
    }

    private fun renderRecommendationLoading() {
        recommendationTilePlacements.clear()
        dismissedRecommendationPlacements.clear()
        blockedRecommendationPlacements.clear()
        homeShelvesContainer.removeAllViews()
        addRecommendationHeader()
        homeShelvesContainer.addView(
            text("Finding music…", 12f, secondaryText),
            verticalParams(8)
        )
    }

    private fun renderDiscoveryResults(
        shelves: List<DiscoveryShelf>,
        bucketResults: Map<String, List<CatalogTrack>>,
        generation: Long,
        forYou: List<CatalogTrack>,
        excludedIds: Set<String>,
        forYouReasons: Map<String, String>
    ): Set<String> {
        if (generation != recommendationsGeneration || isFinishing || isDestroyed) return emptySet()
        val renderedShelfIds = linkedSetOf<String>()
        val shelfTracks = shelves.mapNotNull { shelf ->
            val tracks = shelf.buckets.flatMap { bucketResults[it.id].orEmpty() }
                .filterNot { it.url in excludedIds }
                .distinctBy { it.url }
                .take(HOME_POOL_LIMIT)
            if (tracks.isEmpty()) {
                null
            } else {
                renderedShelfIds += shelf.id
                shelf.title to tracks
            }
        }
        recommendationReasons = forYouReasons
        renderRecommendationTiles(forYou, shelfTracks)
        return renderedShelfIds
    }

    private suspend fun searchDiscoveryBucket(
        catalog: YoutubeCatalogRepository,
        bucket: DiscoveryBucket
    ): List<CatalogTrack> {
        val results = searchCatalogSafely(catalog, bucket.query, bucket.scope)
        return filterHomeCandidates(results, bucket)
            .distinctBy { it.url }
    }

    private suspend fun searchCatalogSafely(
        catalog: YoutubeCatalogRepository,
        query: String,
        scope: YoutubeSearchScope
    ): List<CatalogTrack> = try {
        withContext(Dispatchers.IO) { catalog.search(query, scope) }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        emptyList()
    }

    private fun filterHomeCandidates(
        tracks: List<CatalogTrack>,
        bucket: DiscoveryBucket
    ): List<CatalogTrack> {
        val longForm = bucket.id in setOf("study", "ambient", "nature") ||
            (bucket.id.startsWith("explore-") && (bucket.query.contains("long mix", ignoreCase = true) ||
                bucket.query.contains("long duration", ignoreCase = true)))
        // Category queries already constrain the search. Do not require a second "official"
        // marker here: that discarded ordinary catalogue results and left only Nature ambience.
        // Keep real single-track results, including lyrics, covers and remixes.
        val multiTrackTerms = listOf(
            "full album",
            "full albums",
            "album playlist",
            "playlist",
            "compilation",
            "continuous mix",
            "karaoke"
        )
        return tracks.filter { track ->
            val title = track.title.trim()
            val normalizedTitle = title.lowercase()
            val duration = track.durationSeconds ?: return@filter false
            val durationOk = if (longForm) {
                duration >= 8L * 60L
            } else {
                duration in 45L..900L
            }
            title.length >= 2 &&
                durationOk &&
                multiTrackTerms.none(normalizedTitle::contains) &&
                track.url.startsWith("https://")
        }
    }

    private fun rememberDisplayedRecommendations(tracks: List<CatalogTrack>) {
        val distinct = tracks.distinctBy { it.url }.filter { it.url.isNotBlank() }
        if (distinct.isEmpty()) return
        distinct.forEach { displayedRecommendationIds.add(it.url) }
        homeDiscoveryExcludedIds = (homeDiscoveryExcludedIds + distinct.map { it.url }).toList().takeLast(500).toSet()
        homeDiscoveryMemory.recordRecommended(distinct)
        while (displayedRecommendationIds.size > 300) {
            val iterator = displayedRecommendationIds.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        activityScope.launch(Dispatchers.IO) {
            recommendationHistoryWriteMutex.withLock {
                recommendationHistory.remember(distinct)
            }
        }
    }

    private fun prefetchRecommendationAudio(tracks: List<CatalogTrack>) {
        val candidate = tracks.distinctBy { it.url }.firstOrNull() ?: return
        audioPrefetch.enqueue(candidate.url)
    }

    private fun readDiscoveryShelves(): List<DiscoveryShelf> = runCatching {
        val raw = assets.open("genre-buckets.json").bufferedReader().use { it.readText() }
        val source = org.json.JSONObject(raw).getJSONArray("shelves")
        buildList {
            for (index in 0 until source.length()) {
                val item = source.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                val title = item.optString("title").trim()
                val entries = item.optJSONArray("buckets") ?: continue
                val buckets = buildList {
                    for (bucketIndex in 0 until entries.length()) {
                        // Accept both the compact legacy tuple format and named objects.
                        // The shipped genre-buckets.json uses [id, label, query, scope].
                        val tuple = entries.optJSONArray(bucketIndex)
                        val bucket = entries.optJSONObject(bucketIndex)
                        val bucketId = (bucket?.optString("id") ?: tuple?.optString(0)).orEmpty().trim()
                        val label = (bucket?.optString("label") ?: tuple?.optString(1)).orEmpty().trim()
                        val query = (bucket?.optString("query") ?: tuple?.optString(2)).orEmpty().trim()
                        val scopeName = bucket?.optString("scope")
                            ?: tuple?.optString(3)
                            ?: "MUSIC_SONGS"
                        val scope = runCatching {
                            YoutubeSearchScope.valueOf(scopeName)
                        }.getOrDefault(YoutubeSearchScope.MUSIC_SONGS)
                        if (bucketId.isNotEmpty() && label.isNotEmpty() && query.isNotEmpty()) {
                            add(DiscoveryBucket(bucketId, label, query, scope))
                        }
                    }
                }
                if (id.isNotEmpty() && title.isNotEmpty() && buckets.isNotEmpty()) {
                    add(DiscoveryShelf(id, title, buckets))
                }
            }
        }
    }.getOrDefault(emptyList())

    private fun addRecommendationHeader() {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            text("Discover", 21f, primaryText, bold = true),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val status = text("", 11f, secondaryText).apply {
            visibility = View.GONE
            setPadding(0, 0, dp(8), 0)
        }
        recommendationStatusText = status
        header.addView(status, LinearLayout.LayoutParams(-2, -2))
        header.addView(
            NexusUi.actionButton(this, "Reroll", primary = false).apply {
                setOnClickListener { loadHomeShelves(reroll = true) }
            },
            LinearLayout.LayoutParams(-2, dp(48))
        )
        homeShelvesContainer.addView(header, verticalParams(12))
    }

    private fun renderRecommendationTiles(
        forYou: List<CatalogTrack>,
        shelves: List<Pair<String, List<CatalogTrack>>>
    ) {
        homeShelvesContainer.removeAllViews()
        addRecommendationHeader()
        pickedForYouSection = if (forYou.isNotEmpty()) {
            addRecommendationShelf("Picked for you", forYou)?.also {
                addForYouDiagnostics(it, "Loaded saved For You row · waiting for refresh")
            }
        } else {
            createForYouPlaceholder("Finding songs for you...").also {
                homeShelvesContainer.addView(it, verticalParams(8))
            }
        }
        shelves.forEach { (title, tracks) -> addRecommendationShelf(title, tracks) }

        if (forYou.isEmpty() && shelves.isEmpty()) {
            recommendationStatusText?.apply {
                text = "Finding music…"
                visibility = View.VISIBLE
            }
        }
        rememberDisplayedRecommendations(
            (forYou.take(HOME_SHELF_VISIBLE_LIMIT) +
                shelves.flatMap { it.second.take(HOME_SHELF_VISIBLE_LIMIT) }).distinctBy { it.url }
        )
    }

    private fun createForYouPlaceholder(status: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("Picked for you", 17f, primaryText, bold = true), verticalParams(9))
            val statusView = text(status, 12f, secondaryText).also { forYouStatusText = it }
            addView(statusView, verticalParams(4))
            if (BuildConfig.DEBUG) {
                val diagnostics = text("Seeds: 0 · Results: 0 · Timeouts: 0 · Filtered: 0 · waiting", 11f, secondaryText)
                    .apply {
                        setTextIsSelectable(true)
                        setOnClickListener {
                            val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("For You diagnostics", text))
                            Toast.makeText(this@MainActivity, "Diagnostics copied", Toast.LENGTH_SHORT).show()
                        }
                    }
                forYouDebugText = diagnostics
                addView(diagnostics, verticalParams(3))
            }
        }

    private fun addForYouDiagnostics(section: LinearLayout, initial: String) {
        if (!BuildConfig.DEBUG) return
        val status = text(initial, 11f, secondaryText).also { forYouStatusText = it }
        section.addView(status, verticalParams(3))
        val diagnostic = text("Seeds: 0 · Results: 0 · Timeouts: 0 · Filtered: 0 · tap to copy", 10f, secondaryText)
            .apply {
                setTextIsSelectable(true)
                setOnClickListener {
                    val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("For You diagnostics", text))
                    Toast.makeText(this@MainActivity, "Diagnostics copied", Toast.LENGTH_SHORT).show()
                }
            }
        forYouDebugText = diagnostic
        section.addView(diagnostic, verticalParams(2))
    }

    private fun updateForYouStatus(status: String, diagnostics: String? = null) {
        forYouStatusText?.text = status
        if (BuildConfig.DEBUG && diagnostics != null) {
            forYouDebugText?.text = diagnostics + " · tap to copy"
        }
    }

    private fun replacePickedForYouShelf(
        tracks: List<CatalogTrack>,
        generation: Long
    ) {
        if (generation != recommendationsGeneration || isFinishing || isDestroyed) return
        pickedForYouSection?.let(homeShelvesContainer::removeView)
        pickedForYouSection = null
        if (tracks.isNotEmpty()) {
            val section = addRecommendationShelf("Picked for you", tracks)
            if (section != null) {
                addForYouDiagnostics(section, "Found ${tracks.size} songs for you")
                homeShelvesContainer.removeView(section)
                homeShelvesContainer.addView(section, 1.coerceAtMost(homeShelvesContainer.childCount))
                pickedForYouSection = section
            }
        } else {
            val placeholder = createForYouPlaceholder("Finding songs for you...")
            homeShelvesContainer.addView(placeholder, 1.coerceAtMost(homeShelvesContainer.childCount))
            pickedForYouSection = placeholder
        }
        rememberDisplayedRecommendations(tracks)
    }

    private fun addRecommendationShelf(title: String, tracks: List<CatalogTrack>): LinearLayout? {
        if (tracks.isEmpty()) return null

        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        section.addView(
            text(title, 17f, primaryText, bold = true),
            verticalParams(9)
        )
        val horizontal = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        var nextTrackIndex = minOf(HOME_SHELF_VISIBLE_LIMIT, tracks.size)

        fun appendNextTrackBatch() {
            val start = nextTrackIndex
            val end = minOf(nextTrackIndex + HOME_SHELF_VISIBLE_LIMIT, tracks.size)
            while (nextTrackIndex < end) {
                val track = tracks[nextTrackIndex]
                val tile = buildRecommendationTile(track)
                val index = row.childCount
                row.addView(tile)
                recommendationTilePlacements += RecommendationTilePlacement(
                    track = track,
                    tile = tile,
                    row = row,
                    horizontal = horizontal,
                    index = index,
                    scrollX = horizontal.scrollX
                )
                nextTrackIndex++
            }
            // The first batch is recorded by renderRecommendationTiles/appendHomeShelves.
            // Record later batches only when the user actually reveals them horizontally.
            if (start > 0) rememberDisplayedRecommendations(tracks.subList(start, end))
        }

        appendNextTrackBatch()
        horizontal.addView(row)
        horizontal.setOnScrollChangeListener { _, scrollX, _, _, _ ->
            if (nextTrackIndex < tracks.size &&
                scrollX + horizontal.width >= row.width - dp(180)
            ) {
                appendNextTrackBatch()
            }
        }
        section.addView(horizontal, verticalParams(9))
        homeShelvesContainer.addView(section, verticalParams(10))

        // A brief, one-shot arrival transition only; no shimmer or background animation loop.
        if (experienceSettings.effectsShouldBeReduced()) {
            section.alpha = 1f
        } else {
            section.alpha = 0f
            section.translationY = dp(3).toFloat()
            section.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(140L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
        return section
    }

    private fun highResolutionThumbnail(track: CatalogTrack): String? {
        val original = track.thumbnailUrl?.takeIf { it.startsWith("https://") }
        val videoId = runCatching {
            val uri = Uri.parse(track.url)
            val host = uri.host.orEmpty().lowercase()
            val segments = uri.pathSegments
            val candidate = when {
                host == "youtu.be" -> segments.firstOrNull()
                host.endsWith("youtube.com") || host.endsWith("youtube-nocookie.com") ->
                    uri.getQueryParameter("v")
                        ?: segments.windowed(2).firstOrNull {
                            it[0] in setOf("embed", "shorts", "live", "v")
                        }?.get(1)
                else -> null
            }
            candidate?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
        }.getOrNull()
        return videoId?.let { "https://i.ytimg.com/vi/$it/maxresdefault.jpg" } ?: original
    }

    private fun buildRecommendationTile(track: CatalogTrack): LinearLayout {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(158), -2).apply { marginEnd = dp(14) }
        }
        tile.setOnLongClickListener {
            dismissRecommendationSong(track, tile)
            true
        }
        val artFrame = FrameLayout(this)
        val art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(surfaceRaised, NexusDesignSystem.Shape.media)
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val originalThumbnail = track.thumbnailUrl?.takeIf { it.startsWith("https://") }
        val preferredThumbnail = highResolutionThumbnail(track)
        if (preferredThumbnail != null) {
            art.load(preferredThumbnail) {
                listener(onError = { _, _ ->
                    if (originalThumbnail != null && originalThumbnail != preferredThumbnail) {
                        art.load(originalThumbnail)
                    }
                })
            }
        }
        artFrame.addView(art, FrameLayout.LayoutParams(-1, -1))
        artFrame.setOnLongClickListener {
            dismissRecommendationSong(track, tile)
            true
        }
        artFrame.setOnClickListener { startResolvingTrack(track) }
        artFrame.contentDescription = "Play " + track.title
        tile.addView(artFrame, LinearLayout.LayoutParams(-1, dp(158)))

        val detail = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        detail.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setOnClickListener { startResolvingTrack(track) }
                addView(text(track.title.ifBlank { "Untitled" }, 13f, primaryText, bold = true, maxLines = 2))
                addView(text(track.artist ?: track.uploader ?: "Unknown artist", 11f, secondaryText, maxLines = 1).apply {
                    setPadding(0, dp(3), 0, 0)
                })
                if (BuildConfig.DEBUG) {
                    recommendationReasons[track.url]?.let { reason ->
                        addView(text("Why: $reason", 9f, secondaryText, maxLines = 2).apply {
                            setPadding(0, dp(4), 0, 0)
                        })
                    }
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        detail.addView(TextView(this).apply {
            text = "⋮"
            textSize = 20f
            setTextColor(secondaryText)
            gravity = Gravity.CENTER
            minWidth = dp(36)
            minHeight = dp(44)
            contentDescription = "More actions for " + track.title
            setOnClickListener { showTrackMenu(this, track, tile) }
        })
        tile.addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        return tile
    }

    private fun renderSearchResults() {
        searchPanel.resultsContainer.removeAllViews()
        lastSearchResults.forEachIndexed { index, track ->
            searchPanel.resultsContainer.addView(
                resultCard(track),
                verticalParams(if (index == 0) 0 else 8)
            )
        }
    }

    private fun resultCard(track: CatalogTrack): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.rgb(18, 20, 22))
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.argb(125, 218, 222, 226))
            }
            setPadding(dp(10), dp(9), dp(6), dp(9))
            isClickable = true
            isFocusable = true
            setOnClickListener { startResolvingTrack(track) }
            contentDescription = "Play ${track.title.ifBlank { "Untitled" }} by ${track.artist ?: track.uploader ?: "Unknown artist"}"
        }
        val thumbnail = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(surfaceRaised, NexusDesignSystem.Shape.media)
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        track.thumbnailUrl?.let { thumbnail.load(it) }
        card.addView(thumbnail, LinearLayout.LayoutParams(dp(72), dp(72)))

        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        details.addView(text(track.title.ifBlank { "Untitled" }, 14f, primaryText, bold = true, maxLines = 2))
        details.addView(text(track.artist ?: track.uploader ?: "Unknown artist", 12f, secondaryText, maxLines = 1).apply {
            setPadding(0, dp(5), 0, 0)
        })
        val metadata = listOfNotNull(
            track.durationSeconds?.takeIf { it >= 0 }?.let(CatalogFormatting::duration),
            track.viewCount?.takeIf { it >= 0 }?.let(CatalogFormatting::views)
        ).joinToString("  ·  ")
        if (metadata.isNotBlank()) details.addView(text(metadata, 11f, secondaryText).apply {
            setPadding(0, dp(5), 0, 0)
        })
        card.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(TextView(this).apply {
            text = "⋮"
            textSize = 22f
            setTextColor(secondaryText)
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            contentDescription = "More actions for " + track.title
            setOnClickListener { showTrackMenu(this, track) }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        return card
    }

    private fun removeRecommendationCards(
        predicate: (RecommendationTilePlacement) -> Boolean
    ): List<RecommendationTilePlacement> {
        val removed = recommendationTilePlacements.filter(predicate).map { placement ->
            placement.copy(
                index = placement.row.indexOfChild(placement.tile).coerceAtLeast(0),
                scrollX = placement.horizontal.scrollX
            )
        }.sortedWith(compareBy<RecommendationTilePlacement> { it.row.hashCode() }.thenBy { it.index })
        removed.forEach { placement ->
            placement.row.removeView(placement.tile)
            recommendationTilePlacements.removeAll { it.tile === placement.tile }
        }
        return removed
    }

    private fun restoreRecommendationCards(removed: List<RecommendationTilePlacement>) {
        removed.groupBy { it.row }.forEach { (row, placements) ->
            placements.sortedBy { it.index }.forEach { placement ->
                val index = RecommendationCardOrder.insertionIndex(row.childCount, placement.index)
                row.addView(placement.tile, index)
                placement.horizontal.scrollTo(placement.scrollX, 0)
                recommendationTilePlacements += placement
            }
        }
    }

    private fun dismissRecommendationSong(track: CatalogTrack, tile: View? = null) {
        homeDiscoveryMemory.recordNotInterested(track)
        val removed = removeRecommendationCards { placement ->
            if (tile != null) placement.tile === tile
            else placement.track.url == track.url
        }
        dismissedRecommendationPlacements[track.url] =
            (dismissedRecommendationPlacements[track.url].orEmpty() + removed).distinctBy { it.tile }
        AlertDialog.Builder(this)
            .setTitle("Song hidden")
            .setMessage("Only this card is hidden. The artist remains in your recommendations.")
            .setPositiveButton("Undo") { _, _ ->
                homeDiscoveryMemory.undoNotInterested(track)
                restoreRecommendationCards(dismissedRecommendationPlacements.remove(track.url).orEmpty())
            }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun blockRecommendationArtist(track: CatalogTrack) {
        if (!homeDiscoveryMemory.recordBlockArtist(track)) return
        val artistKey = track.artist?.trim()?.lowercase().orEmpty()
        val removed = removeRecommendationCards {
            it.track.artist?.trim()?.lowercase() == artistKey
        }
        blockedRecommendationPlacements[artistKey] =
            (blockedRecommendationPlacements[artistKey].orEmpty() + removed).distinctBy { it.tile }
        AlertDialog.Builder(this)
            .setTitle("Artist blocked")
            .setMessage("Songs attributed to ${track.artist} will be filtered from recommendations. Other artists are unaffected.")
            .setPositiveButton("Undo") { _, _ ->
                homeDiscoveryMemory.undoBlockArtist(track)
                restoreRecommendationCards(blockedRecommendationPlacements.remove(artistKey).orEmpty())
            }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun undoRecommendationDismissal(track: CatalogTrack) {
        homeDiscoveryMemory.undoNotInterested(track)
        restoreRecommendationCards(dismissedRecommendationPlacements.remove(track.url).orEmpty())
        Toast.makeText(this, "Song restored.", Toast.LENGTH_SHORT).show()
    }

    private fun unblockRecommendationArtist(track: CatalogTrack) {
        if (!homeDiscoveryMemory.undoBlockArtist(track)) return
        val artistKey = track.artist?.trim()?.lowercase().orEmpty()
        restoreRecommendationCards(blockedRecommendationPlacements.remove(artistKey).orEmpty())
        Toast.makeText(this, "Artist unblocked.", Toast.LENGTH_SHORT).show()
    }

    private fun showTrackMenu(anchor: View, track: CatalogTrack, recommendationTile: View? = null) {
        PopupMenu(this, anchor).apply {
            menu.add(if (libraryStore.isSaved(track)) "Remove from Saved" else "Save")
            menu.add(if (libraryStore.isWatchLater(track)) "Remove from Watch later" else "Watch later")
            menu.add("Add to playlist")
            menu.add(if (homeDiscoveryMemory.isNotInterested(track)) "Undo Not interested" else "Not interested")
            if (track.artist != null) {
                menu.add(if (homeDiscoveryMemory.isArtistBlocked(track)) "Unblock artist" else "Block artist")
            }
            setOnMenuItemClickListener { item ->
                when (item.title.toString()) {
                    "Save" -> {
                        libraryStore.save(track)
                        NexusHaptics.confirm(anchor, experienceSettings)
                        if (activeContentKey == "search") renderSearchResults()
                    }
                    "Remove from Saved" -> {
                        libraryStore.remove(track)
                        if (activeContentKey == "search") renderSearchResults()
                    }
                    "Watch later" -> {
                        libraryStore.addToWatchLater(track)
                        NexusHaptics.confirm(anchor, experienceSettings)
                    }
                    "Remove from Watch later" -> libraryStore.removeFromWatchLater(track)
                    "Add to playlist" -> showPlaylistChooser(track)
                    "Not interested" -> dismissRecommendationSong(track, recommendationTile)
                    "Undo Not interested" -> undoRecommendationDismissal(track)
                    "Block artist" -> blockRecommendationArtist(track)
                    "Unblock artist" -> unblockRecommendationArtist(track)
                }
                true
            }
            show()
        }
    }

    private fun showPlaylistChooser(track: CatalogTrack) {
        val playlists = listOf("Watch later") + libraryStore.playlistNames() + "New playlist…"
        AlertDialog.Builder(this)
            .setTitle("Add to playlist")
            .setItems(playlists.toTypedArray()) { _, index ->
                when (index) {
                    0 -> libraryStore.addToWatchLater(track)
                    playlists.lastIndex -> promptCreatePlaylist(track)
                    else -> libraryStore.addToPlaylist(track, playlists[index])
                }
                if (index < playlists.lastIndex) {
                    NexusHaptics.confirm(mainScroll, experienceSettings)
                    Toast.makeText(this, "Added to " + playlists[index], Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun promptCreatePlaylist(track: CatalogTrack?) {
        val input = android.widget.EditText(this).apply {
            hint = "Playlist name"
            isSingleLine = true
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("New playlist")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (libraryStore.createPlaylist(name)) {
                    track?.let { libraryStore.addToPlaylist(it, name) }
                    Toast.makeText(this, "Playlist created", Toast.LENGTH_SHORT).show()
                    if (activeContentKey == "playlists") showPlaylists()
                } else {
                    Toast.makeText(this, "Enter a new playlist name.", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun openSourceVideo(track: CatalogTrack) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(track.url))
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, "No app can open this YouTube video.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startResolvingTrack(track: CatalogTrack) {
        playerSubtitle.setOnClickListener(null)
        searchJob?.cancel()
        searchSessionManager?.cancelActive()
        searchJob = null
        // The Home supervisor survives; only its active background extraction is preempted.
        playbackResolutionJob?.cancel()
        playbackResolutionJob = null
        val selection = ++playbackSelectionGeneration
        val trace = NexusPerformance.begin(
            "track_resolve", isActivityStarted,
            "source_id_hash=" + track.url.hashCode().toUInt().toString(16)
        )
        playerSubtitle.text = "Preparing audio…"
        playbackResolutionJob = activityScope.launch {
            try {
                val resolver = CachedAudioResolver(
                    PersistentAudioCacheLookup(this@MainActivity),
                    { url -> repository.resolveAudioWithPriority(url, ExtractorWorkPriority.FOREGROUND) },
                    preferLowBitrate = { AudioNetworkPolicy.shouldPreferLowBitrate(this@MainActivity) }
                )
                val audio = withContext(NexusPerformance.TraceContext(trace)) {
                    audioPrefetch.resolveForPlayback(track.url) { sourceUrl ->
                        resolver.resolve(sourceUrl, trace)
                    }
                }
                if (selection != playbackSelectionGeneration) {
                    NexusPerformance.finish(trace, "superseded")
                    return@launch
                }
                NexusPerformance.event(trace, "audio_resolved", "provider=" + audio.provider)
                showResolved(audio, trace)
            } catch (error: CancellationException) {
                NexusPerformance.finish(trace, "cancelled")
                throw error
            } catch (error: Exception) {
                NexusPerformance.finish(trace, "error=" + error.javaClass.simpleName)
                if (selection == playbackSelectionGeneration) {
                    playerSubtitle.text = "Unavailable here · Open on YouTube"
                    playerSubtitle.setOnClickListener { openSourceVideo(track) }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Couldn't prepare audio")
                        .setMessage("This video may be unavailable for background audio in Nexus. You can try opening the original video in YouTube or your browser.")
                        .setPositiveButton("Open video") { _, _ -> openSourceVideo(track) }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            } finally {
                if (selection == playbackSelectionGeneration) {
                    playbackResolutionJob = null
                }
            }
        }
    }

    private fun showResolved(audio: ResolvedAudio, trace: NexusPerformance.Trace) {
        NexusPerformance.registerPlayback(audio.sourceUrl, trace)
        playerTitle.text = audio.title
        playerSubtitle.text = "Sending audio to player…"
        playerArtwork.load(audio.thumbnailUrl?.takeIf(String::isNotBlank))
        if (::nowPlayingView.isInitialized) nowPlayingView.setArtwork(audio.thumbnailUrl)
        playPauseButton.isEnabled = true
        if (playbackConnection?.play(audio) != true) {
            NexusPerformance.forgetPlayback(audio.sourceUrl)
            NexusPerformance.finish(trace, "player_unavailable")
            playerSubtitle.text = "Player unavailable"
            Toast.makeText(this, "The player could not accept this track. Try selecting it again.", Toast.LENGTH_LONG).show()
            return
        }
        playerSubtitle.text = "Starting playback…"
        val playedTrack = CatalogTrack(
            url = audio.sourceUrl,
            title = audio.title,
            artist = audio.artist,
            thumbnailUrl = audio.thumbnailUrl,
            durationSeconds = audio.durationSeconds,
            viewCount = null,
            uploader = audio.uploader
        )
        libraryStore.recordPlayed(playedTrack)
        homeDiscoveryMemory.recordPlayed(playedTrack)
        Toast.makeText(this, "Starting playback", Toast.LENGTH_SHORT).show()
    }

    private fun text(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean = false,
        maxLines: Int = Int.MAX_VALUE
    ) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        typeface = if (bold) Typeface.create(NexusDesignSystem.Type.interfaceText(this@MainActivity), Typeface.BOLD)
            else NexusDesignSystem.Type.interfaceText(this@MainActivity)
        this.maxLines = maxLines
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        val token = when {
            radiusDp <= 6 -> NexusDesignSystem.Shape.media
            radiusDp <= 12 -> NexusDesignSystem.Shape.control
            else -> NexusDesignSystem.Shape.large
        }
        cornerRadius = dp(token).toFloat()
    }

    private fun verticalParams(top: Int) =
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "${bytes} B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    @SuppressLint("GestureBackNavigation")
    @Deprecated("Use the platform back callback on Android 13 and newer.")
    override fun onBackPressed() {
        if (::nowPlayingView.isInitialized && nowPlayingView.visibility == View.VISIBLE) {
            nowPlayingView.visibility = View.GONE
        } else if (::mainScroll.isInitialized && mainScroll.childCount > 0 && mainScroll.getChildAt(0) !== homeContent) {
            showHome()
        } else {
            finishAffinity()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        when {
            intent.getBooleanExtra(EXTRA_OPEN_YOU, false) -> showYou()
            intent.getBooleanExtra(EXTRA_OPEN_SEARCH, false) -> showSearch()
            intent.getBooleanExtra(EXTRA_OPEN_LIBRARY, false) -> showLibrary("Saved", libraryStore.savedTracks(), allowRemove = true)
            else -> showHome()
        }
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        roomScreen?.onHostStart()
        NexusPerformance.setForeground(true)
        jankMonitor?.setEnabled(true)
        if (::updateStatusText.isInitialized) checkForUpdates()
        updatePlaybackUi(playbackConnection?.snapshot() ?: lastPlaybackSnapshot)
    }

    override fun onStop() {
        roomScreen?.onHostStop()
        isActivityStarted = false
        NexusPerformance.setForeground(false)
        jankMonitor?.setEnabled(false)
        progressHandler.removeCallbacks(progressTicker)
        super.onStop()
    }

    override fun onDestroy() {
        roomScreen?.onHostDestroy()
        roomScreen = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backInvokedCallback?.let(onBackInvokedDispatcher::unregisterOnBackInvokedCallback)
            backInvokedCallback = null
        }
        searchGeneration++
        searchJob?.cancel()
        searchJob = null
        searchSessionManager?.cancelActive()
        recommendationsJob?.cancel()
        recommendationsJob = null
        playbackResolutionJob?.cancel()
        playbackResolutionJob = null
        audioPrefetch.close()
        recommendationsGeneration++
        progressHandler.removeCallbacks(progressTicker)
        playbackConnection?.close()
        playbackConnection = null
        updateCheckJob?.cancel()
        updateCheckJob = null
        downloadJob?.cancel()
        downloadJob = null
        activityScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val FOR_YOU_REQUEST_TIMEOUT_MS = 8_000L
        private const val FOR_YOU_LASTFM_TIMEOUT_MS = 8_000L
        private const val FOR_YOU_OVERALL_TIMEOUT_MS = 30_000L
        private const val HOME_SHELF_TIMEOUT_MS = 6_000L
        private const val HOME_POOL_LIMIT = 40
        private const val HOME_SHELF_VISIBLE_LIMIT = 8
        private const val HOME_HISTORY_LIMIT = 120
        private const val HOME_CACHE_TTL_MS = 6 * 60 * 60 * 1_000L
        const val EXTRA_OPEN_LIBRARY = "com.nexus.music.extra.OPEN_LIBRARY"
        const val EXTRA_OPEN_SEARCH = "com.nexus.music.extra.OPEN_SEARCH"
        const val EXTRA_OPEN_YOU = "com.nexus.music.extra.OPEN_YOU"
    }
}

/** The mini-player exists only while a real media item is actively loaded. Paused items remain visible. */
internal fun shouldShowMiniPlayer(
    snapshot: PlaybackSnapshot,
    recoveryPending: Boolean = false
): Boolean =
    snapshot.sourceId.isNotBlank() &&
        (snapshot.playbackState != Player.STATE_IDLE || recoveryPending) &&
        snapshot.playbackState != Player.STATE_ENDED
