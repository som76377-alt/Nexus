package com.nexus.music.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.nexus.music.ui.NexusDesignSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Lightweight, on-demand PDF book reader. Only the visible page is held as a bitmap.
 * Remote page changes use showPageFromRemote() and never echo back to the room.
 */
class PdfBookReaderView(
    context: Context,
    private val onClose: () -> Unit,
    private val onUserPageChanged: (Int) -> Unit
) : LinearLayout(context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val renderer = PdfPageRenderer()
    private val titleView = TextView(context)
    private val pageImage = ImageView(context)
    private val pageNumber = EditText(context)
    private val pageCountView = TextView(context)
    private val statusView = TextView(context)
    private var pageCount = 0
    private var currentPage = 1
    private var renderGeneration = 0L
    private var touchStartX = 0f
    private var currentBitmap: Bitmap? = null
    private var title = "PDF book"
    private var syncStatus: String? = null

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
                setColor(Color.rgb(238, 234, 224))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.rgb(194, 188, 176))
            }
            elevation = dp(5).toFloat()
            clipChildren = true
            clipToPadding = true
        }
        pageImage.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.rgb(238, 234, 224))
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        paper.addView(pageImage, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(dp(5), dp(5), dp(5), dp(5))
        })
        pageImage.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchStartX = event.x
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val delta = event.x - touchStartX
                    if (abs(delta) > dp(48)) {
                        if (delta < 0f) nextPage() else previousPage()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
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
                val target = text.toString().toIntOrNull()
                if (target != null) goToPage(target)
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
            setOnClickListener {
                pageNumber.text.toString().toIntOrNull()?.let(::goToPage)
            }
        }, LayoutParams(dp(52), dp(44)))
        controls.addView(actionButton("›", 27f).apply {
            contentDescription = "Next page"
            setOnClickListener { nextPage() }
        }, LayoutParams(dp(52), dp(48)))
        addView(controls, LayoutParams(-1, -2))
    }

    fun open(uri: Uri, displayName: String, initialPage: Int = 1) {
        currentBitmap?.let { if (!it.isRecycled) it.recycle() }
        currentBitmap = null
        pageImage.setImageDrawable(null)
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
                currentPage = 1
                pageCountView.text = "/ $pageCount"
                showPage(initialPage.coerceIn(1, pageCount), animate = false, notify = false)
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
        showPage(page.coerceIn(1, pageCount), animate = true, notify = false)
    }

    fun nextPage() = showPage(currentPage + 1, animate = true, notify = true)
    fun previousPage() = showPage(currentPage - 1, animate = true, notify = true)
    fun currentPageNumber(): Int = currentPage
    fun totalPages(): Int = pageCount

    private fun goToPage(page: Int) {
        showPage(page.coerceIn(1, pageCount.coerceAtLeast(1)), animate = true, notify = true)
    }

    private fun showPage(page: Int, animate: Boolean, notify: Boolean) {
        if (pageCount <= 0 || page !in 1..pageCount || page == currentPage && currentBitmap != null) return
        val previous = currentPage
        currentPage = page
        pageNumber.setText(page.toString())
        updateStatus()
        val generation = ++renderGeneration
        val targetWidth = pageImage.width.coerceAtLeast(dp(360))
        scope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    renderer.renderPage(page - 1, targetWidth)
                }
                if (generation != renderGeneration) {
                    bitmap.recycle()
                    return@launch
                }
                val direction = if (page >= previous) -1f else 1f
                if (animate && currentBitmap != null) {
                    pageImage.pivotX = if (direction < 0f) pageImage.width.toFloat() else 0f
                    pageImage.animate().cancel()
                    pageImage.animate().rotationY(direction * 62f).alpha(0.75f)
                        .setDuration(110).setInterpolator(DecelerateInterpolator())
                        .withEndAction {
                            if (generation != renderGeneration) {
                                bitmap.recycle()
                                return@withEndAction
                            }
                            swapBitmap(bitmap)
                            pageImage.rotationY = -direction * 62f
                            pageImage.animate().rotationY(0f).alpha(1f).setDuration(150)
                                .setInterpolator(DecelerateInterpolator()).start()
                        }.start()
                } else {
                    swapBitmap(bitmap)
                    pageImage.rotationY = 0f
                    pageImage.alpha = 1f
                }
                if (notify) onUserPageChanged(page)
            } catch (error: Exception) {
                if (generation == renderGeneration) statusView.text =
                    error.message ?: "Couldn't render this page."
            }
        }
    }

    private fun swapBitmap(bitmap: Bitmap) {
        val old = currentBitmap
        currentBitmap = bitmap
        pageImage.setImageBitmap(bitmap)
        if (old != null && old !== bitmap && !old.isRecycled) old.recycle()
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
        renderer.close()
        currentBitmap?.let { if (!it.isRecycled) it.recycle() }
        currentBitmap = null
        scope.cancel()
        onClose()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
