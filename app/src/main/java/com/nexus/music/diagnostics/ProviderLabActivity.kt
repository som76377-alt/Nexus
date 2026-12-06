package com.nexus.music.diagnostics

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.LinkProperties
import android.os.Bundle
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.nexus.music.BuildConfig
import com.nexus.music.catalog.OkHttpDownloader
import com.nexus.music.catalog.InvidiousStreamProviderAdapter
import com.nexus.music.catalog.PipedStreamProviderAdapter
import com.nexus.music.catalog.ProviderResolverChain
import com.nexus.music.catalog.InMemoryProviderHealthStore
import com.nexus.music.catalog.ProviderOperation
import com.nexus.music.catalog.StreamProvider
import com.nexus.music.catalog.StreamProviderAdapter
import com.nexus.music.catalog.ProviderInstanceDiscovery
import com.nexus.music.catalog.ProviderHttpException as CatalogProviderHttpException
import com.nexus.music.catalog.ExtractorRuntime
import com.nexus.music.catalog.ExtractorWorkPriority
import com.nexus.music.catalog.NewPipeStreamProviderAdapter
import com.nexus.music.catalog.StreamProbe
import com.nexus.music.catalog.YoutubeSearchScope
import com.nexus.music.playback.AudioCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** Each Lab run receives disposable health state, never the production preferences store. */
internal fun createProviderLabHealthStore(): InMemoryProviderHealthStore = InMemoryProviderHealthStore()

/** Hidden, opt-in diagnostic. It deliberately performs real network and audible playback tests. */
class ProviderLabActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var report: TextView
    private lateinit var runButton: Button
    private lateinit var surveyButton: Button
    private lateinit var providerSpinner: Spinner
    private lateinit var failureSpinner: Spinner
    private lateinit var stream403Seconds: EditText
    private lateinit var healthStore: InMemoryProviderHealthStore
    private val chaos by lazy { if (BuildConfig.DEBUG) ProviderLabChaosFactory.create() else null }
    private var running = false
    private val labScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Provider Lab"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        status = TextView(this).apply {
            text = "Tests five fixed YouTube samples against one selected provider across default, IPv4-only and IPv6-only networking. Successful cells play audio for 10 seconds."
        }
        providerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@ProviderLabActivity,
                android.R.layout.simple_spinner_dropdown_item,
                StreamProvider.DEFAULT_ORDER.map { it.key }
            )
        }
        failureSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@ProviderLabActivity,
                android.R.layout.simple_spinner_dropdown_item,
                ProviderLabFailure.entries.map { it.name }
            )
        }
        stream403Seconds = EditText(this).apply {
            hint = "Force stream HTTP 403 after seconds (0 = off)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText("0")
        }
        runButton = Button(this).apply {
            text = "Run Provider Lab"
            setOnClickListener { runLab() }
        }
        report = TextView(this).apply { textSize = 12f; setTextIsSelectable(true) }
        val copy = Button(this).apply {
            text = "Copy report"
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Nexus Provider Lab", report.text))
                status.text = "Report copied."
            }
        }
        root.addView(status)
        if (BuildConfig.DEBUG && chaos != null) {
            root.addView(TextView(this).apply { text = "Provider" })
            root.addView(providerSpinner)
            root.addView(TextView(this).apply { text = "Force provider failure (debug only)" })
            root.addView(failureSpinner)
            root.addView(stream403Seconds)
        }
        root.addView(runButton)
        surveyButton = Button(this).apply {
            text = "Run NewPipe latency survey (100)"
            setOnClickListener { runLatencySurvey() }
        }
        if (BuildConfig.DEBUG) root.addView(surveyButton)
        root.addView(copy)
        root.addView(ScrollView(this).apply { addView(report) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun runLab() {
        if (running) return
        running = true
        healthStore = createProviderLabHealthStore()
        runButton.isEnabled = false
        report.text = ""
        labScope.launch {
            val rows = mutableListOf<ProviderLabReportFormatter.Cell>()
            val network = networkSummary()
            val provider = StreamProvider.DEFAULT_ORDER.first { it.key == providerSpinner.selectedItem.toString() }
            val failure = if (BuildConfig.DEBUG) {
                ProviderLabFailure.valueOf(failureSpinner.selectedItem.toString())
            } else ProviderLabFailure.NONE
            val forced403Seconds = if (BuildConfig.DEBUG) {
                stream403Seconds.text.toString().toIntOrNull()?.coerceIn(0, 300) ?: 0
            } else 0
            status.text = "Running 15 checks · ${provider.key} · failure=${failure.name} · stream403=${forced403Seconds}s"
            suspend fun executeCells() {
                for (sample in SAMPLES) {
                    for (family in FamilyMode.entries) {
                        status.text = "${provider.key} · ${sample.label} · ${family.label}"
                        rows += runCell(sample, family, provider, failure, forced403Seconds)
                        report.text = formatReport(network, rows)
                    }
                }
            }
            try {
                if (provider == StreamProvider.NEWPIPE) {
                    // The diagnostic owns NewPipe exclusively for all 15 cells. A foreground
                    // request can preempt this cancellable job; restore the app downloader first.
                    ExtractorRuntime.withExclusiveDownloader(
                        ExtractorRuntime.normalDownloader,
                        ExtractorWorkPriority.DIAGNOSTIC
                    ) {
                        try {
                            executeCells()
                        } finally {
                            withContext(NonCancellable) {
                                ExtractorRuntime.withDownloader(ExtractorRuntime.normalDownloader) { Unit }
                            }
                        }
                    }
                } else {
                    executeCells()
                }
            } finally {
                report.text = formatReport(network, rows)
                status.text = "Finished · ${rows.count { it.ok }}/${rows.size} checks passed. Copy the report and share it."
                runButton.isEnabled = true
                running = false
            }
        }
    }

    /**
     * E1 measurement mode. It exercises NewPipe directly and never changes production health,
     * provider order, or resolver timing. Force-stop before opening Provider Lab for a cold sample.
     */
    private fun formatSurveyReport(
        records: List<ProviderLabSurveyReportFormatter.Record>
    ): String = ProviderLabSurveyReportFormatter.format(
        records = records,
        appVersion = BuildConfig.VERSION_NAME,
        deviceModel = android.os.Build.MODEL,
        apiLevel = android.os.Build.VERSION.SDK_INT
    )

    private fun runLatencySurvey() {
        if (running) return
        running = true
        runButton.isEnabled = false
        surveyButton.isEnabled = false
        report.text = ""
        labScope.launch {
            val records = mutableListOf<ProviderLabSurveyReportFormatter.Record>()
            val candidates = mutableListOf<Pair<String, com.nexus.music.catalog.CatalogTrack>>()
            val adapter = NewPipeStreamProviderAdapter(OkHttpDownloader())
            val network = networkSummary()
            status.text = "E1 · measuring 50 NewPipe first-page searches · $network"
            try {
                repeat(SURVEY_SEARCH_COUNT) { index ->
                    val query = SURVEY_QUERIES[index % SURVEY_QUERIES.size]
                    val startedNs = System.nanoTime()
                    val timestamp = System.currentTimeMillis()
                    try {
                        val results = adapter.search(query, YoutubeSearchScope.EVERYTHING)
                        candidates += results.take(5).map { query to it }
                        records += ProviderLabSurveyReportFormatter.Record(
                            operation = "SEARCH",
                            timestampEpochMs = timestamp,
                            transport = network,
                            sampleContext = if (index == 0) "first-in-process" else "repeat-in-process",
                            pageIndex = 1,
                            elapsedMs = elapsedMs(startedNs),
                            outcome = if (results.isEmpty()) "EMPTY" else "OK",
                            failureClass = null,
                            query = query
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        records += ProviderLabSurveyReportFormatter.Record(
                            operation = "SEARCH",
                            timestampEpochMs = timestamp,
                            transport = network,
                            sampleContext = if (index == 0) "first-in-process" else "repeat-in-process",
                            pageIndex = 1,
                            elapsedMs = elapsedMs(startedNs),
                            outcome = "FAIL",
                            failureClass = error.javaClass.simpleName,
                            query = query
                        )
                    }
                    report.text = formatSurveyReport(records)
                    status.text = "E1 · search ${index + 1}/$SURVEY_SEARCH_COUNT · candidates=${candidates.size}"
                    if (index + 1 < SURVEY_SEARCH_COUNT) delay(SURVEY_SAMPLE_GAP_MS)
                }

                val resolveCandidates = candidates.take(SURVEY_RESOLVE_COUNT)
                val probe = StreamProbe()
                resolveCandidates.forEachIndexed { index, (query, track) ->
                    val startedNs = System.nanoTime()
                    val timestamp = System.currentTimeMillis()
                    try {
                        probe.validate(adapter.resolveAudio(track.url))
                        records += ProviderLabSurveyReportFormatter.Record(
                            operation = "RESOLVE+PROBE",
                            timestampEpochMs = timestamp,
                            transport = network,
                            sampleContext = if (index == 0) "first-resolve-after-search" else "repeat-resolve-after-search",
                            pageIndex = 1,
                            elapsedMs = elapsedMs(startedNs),
                            outcome = "OK",
                            failureClass = null,
                            query = query
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        records += ProviderLabSurveyReportFormatter.Record(
                            operation = "RESOLVE+PROBE",
                            timestampEpochMs = timestamp,
                            transport = network,
                            sampleContext = if (index == 0) "first-resolve-after-search" else "repeat-resolve-after-search",
                            pageIndex = 1,
                            elapsedMs = elapsedMs(startedNs),
                            outcome = "FAIL",
                            failureClass = error.javaClass.simpleName,
                            query = query
                        )
                    }
                    report.text = formatSurveyReport(records)
                    status.text = "E1 · resolve+probe ${index + 1}/${resolveCandidates.size}"
                    if (index + 1 < resolveCandidates.size) delay(SURVEY_SAMPLE_GAP_MS)
                }
            } finally {
                report.text = formatSurveyReport(records)
                val searches = records.count { it.operation == "SEARCH" }
                val resolves = records.count { it.operation == "RESOLVE+PROBE" }
                status.text = "E1 finished · searches=$searches · resolves=$resolves · network=$network. Copy the full report."
                runButton.isEnabled = true
                surveyButton.isEnabled = true
                running = false
            }
        }
    }

    private suspend fun runCell(sample: Sample, family: FamilyMode, provider: StreamProvider, failure: ProviderLabFailure, forced403Seconds: Int): ProviderLabReportFormatter.Cell {
        val started = System.nanoTime()
        var httpCode: Int? = null
        return try {
            val client = clientFor(family)
            val newPipeDownloader = if (provider == StreamProvider.NEWPIPE) OkHttpDownloader(client) else null
            val baseAdapter = adapterFor(provider, client, newPipeDownloader)
            val testAdapter = chaos?.wrap(baseAdapter, provider, failure) ?: baseAdapter
            val resolver = ProviderResolverChain(
                adapters = listOf(testAdapter),
                healthStore = healthStore,
                providerOrder = listOf(provider),
                hedgeDelayMs = 0L
            )
            suspend fun resolveSample(): com.nexus.music.catalog.ResolvedAudio {
                val sourceUrl = resolver.search(sample.id, YoutubeSearchScope.EVERYTHING)
                    .firstOrNull { videoId(it.url) == sample.id }?.url
                    ?: throw IllegalStateException("Search did not return the fixed sample ID")
                return resolver.resolveAudio(sourceUrl)
            }
            val audio = resolveSample()

            httpCode = runInterruptible(Dispatchers.IO) {
                client.newCall(
                    Request.Builder().url(audio.audioUrl).header("Range", "bytes=0-1023").build()
                ).execute().use { response ->
                    val code = response.code
                    if (!response.isSuccessful) throw ProviderHttpException(code, "Audio probe rejected")
                    val bytes = response.body?.byteStream()?.use { stream ->
                        val buffer = ByteArray(1024)
                        val count = stream.read(buffer)
                        if (count > 0) buffer.copyOf(count) else byteArrayOf()
                    } ?: byteArrayOf()
                    if (bytes.isEmpty()) throw ProviderHttpException(code, "Audio probe returned no bytes")
                    code
                }
            }
            playForTenSeconds(audio.audioUrl, client, forced403Seconds)
            ProviderLabReportFormatter.Cell(
                provider.key, sample.id, family.label, true, null, httpCode,
                elapsedMs(started)
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (error is ProviderHttpException) httpCode = error.code
            if (error is CatalogProviderHttpException) httpCode = error.statusCode
            if (generateSequence(error) { it.cause }.any { it.message?.contains("forced HTTP 403") == true }) {
                httpCode = 403
            }
            ProviderLabReportFormatter.Cell(
                provider.key, sample.id, family.label, false,
                error::class.java.simpleName + error.message?.let { ": ${it.take(90)}" }.orEmpty(),
                httpCode, elapsedMs(started)
            )
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun playForTenSeconds(url: String, client: OkHttpClient, forced403Seconds: Int) {
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(chaos?.wrapMediaDataSource(OkHttpDataSource.Factory(client), forced403Seconds) ?: OkHttpDataSource.Factory(client)))
            .build()
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true
            )
            player.setMediaItem(MediaItem.fromUri(url))
            player.prepare()
            player.play()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25)
            var beganAt: Long? = null
            while (System.nanoTime() < deadline) {
                player.playerError?.let { throw IllegalStateException(it.errorCodeName + ": " + it.message) }
                if (player.isPlaying) {
                    if (beganAt == null) beganAt = System.nanoTime()
                    if (System.nanoTime() - beganAt >= TimeUnit.SECONDS.toNanos(10)) return
                }
                delay(100)
            }
            throw IllegalStateException("Media3 did not sustain 10 seconds of playback")
        } finally {
            player.release()
        }
    }

    private fun adapterFor(
        provider: StreamProvider,
        client: OkHttpClient,
        newPipeDownloader: OkHttpDownloader?
    ): StreamProviderAdapter {
        val discovery = ProviderInstanceDiscovery(this)
        return when (provider) {
            StreamProvider.NEWPIPE -> NewPipeStreamProviderAdapter(newPipeDownloader ?: OkHttpDownloader(client))
            StreamProvider.PIPED -> PipedStreamProviderAdapter(
                (BuildConfig.PIPED_API_ENDPOINTS.split(',').filter(String::isNotBlank) +
                    discovery.cachedEndpoints(StreamProvider.PIPED)).distinct(),
                client
            )
            StreamProvider.INVIDIOUS -> InvidiousStreamProviderAdapter(
                (BuildConfig.INVIDIOUS_API_ENDPOINTS.split(',').filter(String::isNotBlank) +
                    discovery.cachedEndpoints(StreamProvider.INVIDIOUS)).distinct(),
                client
            )
            StreamProvider.YOUTUBE_DATA_API -> throw IllegalArgumentException("YouTube Data API is search-only.")
        }
    }

    private fun formatReport(
        network: String,
        cells: List<ProviderLabReportFormatter.Cell>
    ): String {
        val now = System.currentTimeMillis()
        val health = StreamProvider.DEFAULT_ORDER.flatMap { provider ->
            ProviderOperation.entries.map { operation ->
                val value = healthStore.get(provider, operation)
                ProviderLabReportFormatter.ProviderHealthRow(
                    provider = provider.key,
                    operation = operation.key,
                    consecutiveFailures = value.consecutiveFailures,
                    lastSuccessEpochMs = value.lastSuccessEpochMs,
                    lastError = value.lastErrorClass?.name,
                    cooldownRemainingMs = (value.cooldownUntilEpochMs - now).coerceAtLeast(0L)
                )
            }
        }
        val cacheBytes = runCatching { AudioCacheStore.usedBytes(this) }.getOrDefault(0L)
        val config = "local-v0 · order=${BuildConfig.STREAM_PROVIDER_ORDER}"
        return ProviderLabReportFormatter.format(
            appVersion = BuildConfig.VERSION_NAME,
            flavor = if (BuildConfig.DEBUG) "debug" else "release",
            network = network,
            cacheBytes = cacheBytes,
            configVersion = config,
            providerHealth = health,
            cells = cells
        )
    }

    private fun clientFor(mode: FamilyMode): OkHttpClient {
        val dns = if (mode == FamilyMode.DEFAULT) Dns.SYSTEM else object : Dns {
            override fun lookup(host: String): List<InetAddress> {
                val addresses = Dns.SYSTEM.lookup(host).filter {
                    when (mode) {
                        FamilyMode.IPV4 -> it is Inet4Address
                        FamilyMode.IPV6 -> it is Inet6Address
                        FamilyMode.DEFAULT -> true
                    }
                }
                if (addresses.isEmpty()) throw java.net.UnknownHostException(
                    "No ${mode.label} address available for $host"
                )
                return addresses
            }
        }
        return OkHttpClient.Builder()
            .dns(dns)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .build()
    }

    override fun onDestroy() {
        labScope.cancel()
        super.onDestroy()
    }

    private fun networkSummary(): String {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        val caps = network?.let(cm::getNetworkCapabilities)
        val links: LinkProperties? = network?.let(cm::getLinkProperties)
        val transport = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
            else -> "other/offline"
        }
        val addresses = links?.linkAddresses.orEmpty().map { it.address }
        val v4 = addresses.any { it is Inet4Address }
        val v6 = addresses.any { it is Inet6Address && !it.isLinkLocalAddress }
        return "$transport · IPv4=${if (v4) "yes" else "no"} · IPv6=${if (v6) "yes" else "no"}"
    }

    private fun videoId(url: String): String? = Regex("(?:v=|youtu\\.be/)([A-Za-z0-9_-]{11})")
        .find(url)?.groupValues?.getOrNull(1)

    private fun elapsedMs(started: Long): Long =
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

    private data class Sample(val id: String, val label: String)
    private enum class FamilyMode(val label: String) { DEFAULT("default"), IPV4("IPv4-only"), IPV6("IPv6-only") }
    private class ProviderHttpException(val code: Int, message: String) : java.io.IOException(message)

    companion object {
        private const val SURVEY_SEARCH_COUNT = 50
        private const val SURVEY_RESOLVE_COUNT = 50
        private const val SURVEY_SAMPLE_GAP_MS = 1_500L
        private val SURVEY_QUERIES = listOf(
            "lofi hip hop", "ambient piano", "jazz guitar instrumental", "indie acoustic songs",
            "classical piano", "synthwave mix", "chill electronic", "acoustic covers",
            "movie soundtrack", "nature sounds music", "indian classical instrumental",
            "bollywood acoustic", "japanese city pop", "deep house", "soft rock classics",
            "game music soundtrack", "female vocal jazz", "folk music", "ambient guitar",
            "orchestral music"
        )

        // Fixed IDs cover a popular upload, an obscure upload, long-form video and two live streams.
        private val SAMPLES = listOf(
            Sample("dQw4w9WgXcQ", "popular"),
            Sample("zPGf4liO-KQ", "obscure"),
            Sample("aqz-KE-bpKQ", "long-form"),
            Sample("jfKfPfyJRdk", "live"),
            Sample("5qap5aO4i9A", "live-2")
        )
    }
}
