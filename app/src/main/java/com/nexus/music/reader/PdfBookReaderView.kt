package com.nexus.music.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.LruCache
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.irurueta.android.gl.curl.CurlPage
import com.irurueta.android.gl.curl.CurlTextureView
import com.nexus.music.ui.NexusDesignSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * PDF reader with a real OpenGL 3D page curl. PDF rasterization stays off the UI
 * and GL threads; the curl provider only hands the renderer cached bitmap copies.
 * Remote page changes animate locally but never echo back to the room.
 */
class PdfBookReaderView(
    context: Context,
    private val onClose: () -> Unit,
    private val onUserPageChanged: (Int) -> Unit
) : LinearLayout(context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val renderer = PdfPageRenderer()
    private val titleView = TextView(context)
    private val curlView = CurlTextureView(context)
    private val pageNumber = EditText(context)
    private val pageCountView = TextView(context)
    private val statusView = TextView(context)
    private val pendingPages = ConcurrentHashMap.newKeySet<Int>()
    private val bitmaps = object : LruCache<Int, Bitmap>(16 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)

        override fun entryRemoved(
            evicted: Boolean,
            key: Int,
            oldValue: Bitmap,
            newValue: Bitmap?
        ) {
            if (evicted && oldValue !== newValue && !oldValue.isRecycled) oldValue.recycle()
        }
    }
    private var pageCount = 0
    private var currentPage = 1
    private var renderGeneration = 0L
    private var title = "PDF book"
    private var syncStatus: String? = null
    private var remoteTargetIndex: Int? = null
    private var suppressNextPageChange = false
    private var lastRenderWidth = 0

    private val pageProvider = object : CurlTextureView.PageProvider {
        override val pageCount: Int
            get() = this@PdfBookReaderView.pageCount

        override fun updatePage(
            page: CurlPage,
            width: Int,
            height: Int,
            index: Int,
            backIndex: Int?
        ) {
            page.setColor(Color.rgb(247, 245, 239), CurlPage.SIDE_BOTH)
            if (index !in 0 until this@PdfBookReaderView.pageCount) return

            val front = bitmapOrRequest(index, width)
            if (front != null) {
                page.setTexture(front.copy(Bitmap.Config.ARGB_8888, false), CurlPage.SIDE_FRONT)
            }

            // A turned sheet reveals the next PDF page on its reverse side.
            val reverseIndex = backIndex ?: (index + 1)
            if (reverseIndex in 0 until this@PdfBookReaderView.pageCount) {
                val back = bitmapOrRequest(reverseIndex, width)
                if (back != null) {
                    page.setTexture(back.copy(Bitmap.Config.ARGB_8888, false), CurlPage.SIDE_BACK)
                }
            }
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(NexusDesignSystem.Palette.canvas)
        setPadding(dp(12), dp(8), dp(12), dp(12))

        val toolbar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val close = actionButton("‹", 38f).apply {
            contentDescription = "Close book"
            setOnClickListener { closeReader() }
        }
        titleView.apply {
            textSize = 15f
            setTextColor(NexusDesignSystem.Palette.foreground)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        toolbar.addView(close, LayoutParams(dp(46), dp(46)))
        toolbar.addView(titleView, LayoutParams(0, -2, 1f))
        addView(toolbar, LayoutParams(-1, -2))

        statusView.apply {
            text = "Opening PDF…"
            textSize = 11f
            setTextColor(NexusDesignSystem.Palette.muted)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(6))
        }
        addView(statusView, LayoutParams(-1, -2))

        val paper = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.rgb(232, 228, 218))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.rgb(190, 184, 172))
            }
            elevation = dp(5).toFloat()
            clipChildren = true
            clipToPadding = true
        }
        curlView.apply {
            setBackgroundColor(Color.rgb(232, 228, 218))
            viewMode = CurlTextureView.SHOW_ONE_PAGE
            renderLeftPage = false
            allowLastPageCurl = false
            animationDurationTime = 390
            pageJumpDurationTime = 520L
            maxCurlSplitsInMesh = 14
            colorFactorOffsetInMesh = 0.36f
            pageProvider = this@PdfBookReaderView.pageProvider
            currentIndexChangedListener = object : CurlTextureView.CurrentIndexChangedListener {
                override fun onCurrentIndexChanged(view: CurlTextureView, currentIndex: Int) {
                    if (currentIndex !in 0 until pageCount) return
                    val remote = remoteTargetIndex
                    if (suppressNextPageChange) {
                        suppressNextPageChange = false
                    } else if (remote != null && currentIndex == remote) {
                        remoteTargetIndex = null
                    } else if (remote == null) {
                        onUserPageChanged(currentIndex + 1)
                    }
                    currentPage = currentIndex + 1
                    pageNumber.setText(currentPage.toString())
                    updateStatus()
                    prefetchAround(currentIndex, lastRenderWidth.takeIf { it > 0 } ?: width)
                }
            }
        }
        paper.addView(curlView, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(dp(5), dp(5), dp(5), dp(5))
        })
        addView(paper, LayoutParams(-1, 0, 1f).apply {
            setMargins(dp(4), dp(4), dp(4), dp(10))
        })

        val controls = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
        }
        controls.addView(actionButton("‹", 27f).apply {
            contentDescription = "Previous page"
            setOnClickListener { previousPage() }
        }, LayoutParams(dp(52), dp(48)))
        pageNumber.apply {
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(NexusDesignSystem.Palette.foreground)
            setHintTextColor(NexusDesignSystem.Palette.muted)
            hint = "Page"
            background = GradientDrawable().apply {
                setColor(NexusDesignSystem.Palette.surface)
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(5), 0, dp(5), 0)
            setOnEditorActionListener { _, _, _ ->
                text.toString().toIntOrNull()?.let(::goToPage)
                true
            }
        }
        controls.addView(pageNumber, LayoutParams(dp(64), dp(44)))
        pageCountView.apply {
            textSize = 12f
            setTextColor(NexusDesignSystem.Palette.muted)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        controls.addView(pageCountView, LayoutParams(-2, dp(44)))
        controls.addView(actionButton("Go", 13f).apply {
            setOnClickListener { pageNumber.text.toString().toIntOrNull()?.let(::goToPage) }
        }, LayoutParams(dp(52), dp(44)))
        controls.addView(actionButton("›", 27f).apply {
            contentDescription = "Next page"
            setOnClickListener { nextPage() }
        }, LayoutParams(dp(52), dp(48)))
        addView(controls, LayoutParams(-1, -2))
    }

    fun open(uri: Uri, displayName: String, initialPage: Int = 1) {
        clearBitmapCache()
        title = displayName.ifBlank { "PDF book" }
        titleView.text = title
        statusView.text = "Preparing pages…"
        val generation = ++renderGeneration
        scope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    renderer.open(context.applicationContext, uri)
                    renderer.pageCount
                }
                if (generation != renderGeneration) return@launch
                if (count <= 0) throw IllegalStateException("This PDF contains no readable pages.")
                pageCount = count
                currentPage = initialPage.coerceIn(1, count)
                pageCountView.text = "/ $pageCount"
                lastRenderWidth = curlView.width.coerceAtLeast(dp(480))
                curlView.pageProvider = pageProvider
                prefetchAround(currentPage - 1, lastRenderWidth) {
                    if (generation == renderGeneration) {
                        suppressNextPageChange = true
                        curlView.setCurrentIndex(currentPage - 1)
                        pageNumber.setText(currentPage.toString())
                        updateStatus()
                    }
                }
            } catch (error: Exception) {
                if (generation == renderGeneration) {
                    statusView.text = error.message ?: "Unable to open this PDF."
                    Toast.makeText(context, statusView.text, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun setSyncStatus(message: String) {
        syncStatus = message
        if (pageCount > 0) updateStatus()
    }

    private fun updateStatus() {
        val pageText = "Page $currentPage of $pageCount"
        statusView.text = syncStatus?.let { "$pageText · $it" } ?: pageText
    }

    fun showPageFromRemote(page: Int) {
        if (pageCount <= 0) return
        val target = page.coerceIn(1, pageCount) - 1
        if (target == curlView.currentIndex) {
            remoteTargetIndex = null
            currentPage = target + 1
            pageNumber.setText(currentPage.toString())
            updateStatus()
            return
        }
        remoteTargetIndex = target
        prefetchAround(target, lastRenderWidth.takeIf { it > 0 } ?: curlView.width) {
            if (remoteTargetIndex == target) curlView.setSmoothCurrentIndex(target)
        }
    }

    fun nextPage() = goToPage(currentPage + 1)
    fun previousPage() = goToPage(currentPage - 1)
    fun currentPageNumber(): Int = currentPage
    fun totalPages(): Int = pageCount

    private fun goToPage(page: Int) {
        if (pageCount <= 0) return
        val target = page.coerceIn(1, pageCount) - 1
        if (target == curlView.currentIndex) return
        prefetchAround(target, lastRenderWidth.takeIf { it > 0 } ?: curlView.width) {
            curlView.setSmoothCurrentIndex(target)
        }
    }

    private fun bitmapOrRequest(index: Int, width: Int): Bitmap? {
        bitmaps.get(index)?.let { return it }
        prefetchPage(index, width)
        return null
    }

    private fun prefetchAround(center: Int, width: Int, onReady: (() -> Unit)? = null) {
        if (pageCount <= 0 || width <= 0) {
            onReady?.invoke()
            return
        }
        val indices = listOf(center - 1, center, center + 1, center + 2)
            .filter { it in 0 until pageCount }
        scope.launch {
            indices.forEach { index -> loadPageIntoCache(index, width) }
            curlView.post {
                if (renderGeneration > 0) onReady?.invoke()
            }
        }
    }

    private fun prefetchPage(index: Int, width: Int) {
        if (index !in 0 until pageCount || width <= 0 || bitmaps.get(index) != null) return
        scope.launch { loadPageIntoCache(index, width) }
    }

    private suspend fun loadPageIntoCache(index: Int, width: Int) {
        if (bitmaps.get(index) != null || !pendingPages.add(index)) return
        try {
            val bitmap = withContext(Dispatchers.IO) { renderer.renderPage(index, width) }
            bitmaps.put(index, bitmap)
        } finally {
            pendingPages.remove(index)
        }
    }

    private fun clearBitmapCache() {
        bitmaps.evictAll()
        pendingPages.clear()
    }

    private fun actionButton(label: String, size: Float): TextView =
        TextView(context).apply {
            text = label
            textSize = size
            gravity = Gravity.CENTER
            setTextColor(NexusDesignSystem.Palette.foreground)
            background = GradientDrawable().apply {
                setColor(NexusDesignSystem.Palette.surface)
                cornerRadius = dp(13).toFloat()
            }
            isClickable = true
            isFocusable = true
        }

    fun closeReader() {
        renderGeneration++
        curlView.pageProvider = null
        clearBitmapCache()
        renderer.close()
        scope.cancel()
        onClose()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
