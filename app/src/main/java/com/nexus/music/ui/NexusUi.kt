package com.nexus.music.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.text.TextUtils
import android.graphics.Typeface

/**
 * Shared, programmatic UI building blocks for Nexus Activities.
 *
 * Keep this layer presentation-only: navigation callbacks and playback actions are supplied
 * by the owning Activity, while room and playback state remain owned by their existing services.
 */
object NexusUi {
    object Colors {
        // Compatibility facade: existing screens migrate to semantic tokens incrementally.
        val background: Int get() = NexusDesignSystem.Palette.background
        val surface: Int get() = NexusDesignSystem.Palette.surface
        val raised: Int get() = NexusDesignSystem.Palette.raised
        val accent: Int get() = NexusDesignSystem.Palette.accent
        val foreground: Int get() = NexusDesignSystem.Palette.foreground
        val muted: Int get() = NexusDesignSystem.Palette.muted
        val accentForeground: Int get() = NexusDesignSystem.Palette.accentForeground
    }

    object Spacing {
        const val screenHorizontal = 20
        const val screenVertical = 24
        const val controlHeight = 48
        const val navigationHeight = 56
        const val miniPlayerArtwork = 48
        const val bottomControlsGap = 10
        const val bottomControlsEdgeInset = 6
        const val bottomContentClearance = 16
    }

    enum class NavigationTab { HOME, SEARCH, ROOMS, YOU }

    data class MiniPlayerViews(
        val container: LinearLayout,
        val progress: SeekBar,
        val artwork: ImageView,
        val title: TextView,
        val subtitle: TextView,
        val playPause: ImageButton,
        val rewind: ImageButton,
        val forward: ImageButton,
        val playlist: ImageButton,
        val elapsed: TextView,
        val duration: TextView
    )

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun rounded(context: Context, color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(context, when {
            radiusDp <= 6 -> NexusDesignSystem.Shape.media
            radiusDp <= 12 -> NexusDesignSystem.Shape.control
            else -> NexusDesignSystem.Shape.large
        }).toFloat()
        }

    fun text(
        context: Context,
        value: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        maxLines: Int = Int.MAX_VALUE
    ): TextView = TextView(context).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        typeface = if (bold) NexusDesignSystem.Type.interfaceText(context).let { Typeface.create(it, Typeface.BOLD) } else NexusDesignSystem.Type.interfaceText(context)
        this.maxLines = maxLines
        ellipsize = TextUtils.TruncateAt.END
    }

    fun actionButton(
        context: Context,
        value: String,
        primary: Boolean
    ): Button = Button(context).apply {
        text = value
        textSize = 12f
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(context, Spacing.controlHeight)
        minimumHeight = dp(context, Spacing.controlHeight)
        setPadding(dp(context, 12), 0, dp(context, 12), 0)
        setTextColor(Colors.foreground)
        typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
        background = rounded(context, Colors.raised, NexusDesignSystem.Shape.control)
    }

    fun bottomNavigation(
        context: Context,
        selected: NavigationTab,
        onHome: () -> Unit,
        onSearch: () -> Unit,
        onRoom: () -> Unit,
        onYou: () -> Unit
    ): BottomNavigation = BottomNavigation(
        context = context,
        selected = selected,
        onHome = onHome,
        onSearch = onSearch,
        onRoom = onRoom,
        onYou = onYou
    )

    /**
     * Shared floating navigation capsule. The selection surface stays in place behind the
     * icon row and translates between equal-width destinations; Activities keep this view
     * alive when switching their content so the movement remains continuous.
     */
    class BottomNavigation internal constructor(
        context: Context,
        selected: NavigationTab,
        private val onHome: () -> Unit,
        private val onSearch: () -> Unit,
        private val onRoom: () -> Unit,
        private val onYou: () -> Unit
    ) : FrameLayout(context) {
        private val destinations = listOf(
            NavigationTab.HOME,
            NavigationTab.SEARCH,
            NavigationTab.ROOMS,
            NavigationTab.YOU
        )
        private val selectedSurface = View(context)
        private val iconButtons = LinkedHashMap<NavigationTab, ImageButton>()
        private val iconRow = LinearLayout(context)
        private var selectedDestination = selected

        init {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NexusUi.dp(context, NexusUi.Spacing.navigationHeight / 2).toFloat()
                setColor(Color.rgb(6, 7, 8))
                setStroke(NexusUi.dp(context, 1), Color.argb(150, 218, 222, 226))
            }
            setPadding(NexusUi.dp(context, 5), NexusUi.dp(context, 5), NexusUi.dp(context, 5), NexusUi.dp(context, 5))
            clipChildren = true
            clipToPadding = true
            contentDescription = "Main navigation"

            selectedSurface.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NexusUi.dp(context, (NexusUi.Spacing.navigationHeight - 10) / 2).toFloat()
                setColor(Color.rgb(232, 235, 238))
                setStroke(NexusUi.dp(context, 1), Color.WHITE)
            }
            addView(
                selectedSurface,
                LayoutParams(0, LayoutParams.MATCH_PARENT, Gravity.TOP or Gravity.START)
            )

            iconRow.orientation = LinearLayout.HORIZONTAL
            iconRow.gravity = Gravity.CENTER
            addView(iconRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            destinations.forEach { destination ->
                val button = ImageButton(context).apply {
                    setImageDrawable(NavigationGlyphDrawable(context, destination))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setPadding(0, 0, 0, 0)
                    minimumWidth = 0
                    minimumHeight = NexusUi.dp(context, 40)
                    isFocusable = true
                    isClickable = true
                    background = RippleDrawable(
                        ColorStateList.valueOf(Color.argb(24, 255, 255, 255)),
                        null,
                        GradientDrawable().apply {
                            setColor(Color.WHITE)
                            cornerRadius = NexusUi.dp(context, 20).toFloat()
                        }
                    )
                    setOnClickListener {
                        val navigate: () -> Unit = {
                            when (destination) {
                                NavigationTab.HOME -> onHome()
                                NavigationTab.SEARCH -> onSearch()
                                NavigationTab.ROOMS -> onRoom()
                                NavigationTab.YOU -> onYou()
                            }
                        }
                        if (selectedDestination == destination) {
                            navigate()
                        } else {
                            selectedDestination = destination
                            syncIconStates()
                            positionSelectedSurface(animate = true)
                            navigate()
                        }
                    }
                }
                iconButtons[destination] = button
                iconRow.addView(button, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            }

            syncIconStates()
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                positionSelectedSurface(animate = false)
            }
        }

        fun setSelected(destination: NavigationTab) {
            if (selectedDestination == destination) return
            selectedDestination = destination
            syncIconStates()
            positionSelectedSurface(animate = true)
        }

        private fun syncIconStates() {
            iconButtons.forEach { (destination, button) ->
                val selected = destination == selectedDestination
                button.setColorFilter(
                    if (selected) Color.rgb(8, 9, 10) else Color.rgb(238, 240, 242)
                )
                button.isSelected = selected
                button.contentDescription = when (destination) {
                    NavigationTab.HOME -> "Home"
                    NavigationTab.SEARCH -> "Search"
                    NavigationTab.ROOMS -> "Rooms"
                    NavigationTab.YOU -> "You"
                } + if (selected) ", selected" else ""
            }
        }

        private fun positionSelectedSurface(
            animate: Boolean,
            onAnimationEnd: (() -> Unit)? = null
        ) {
            val availableWidth = width - paddingLeft - paddingRight
            val availableHeight = height - paddingTop - paddingBottom
            if (availableWidth <= 0 || availableHeight <= 0) return

            val slotWidth = availableWidth / destinations.size
            val params = selectedSurface.layoutParams as LayoutParams
            if (params.width != slotWidth || params.height != availableHeight) {
                params.width = slotWidth
                params.height = availableHeight
                selectedSurface.layoutParams = params
            }
            val targetX = destinations.indexOf(selectedDestination) * slotWidth.toFloat()
            selectedSurface.animate().cancel()
            if (animate && selectedSurface.isLaidOut) {
                val animator = selectedSurface.animate()
                    .translationX(targetX)
                    .setDuration(340L)
                    .setInterpolator(PathInterpolator(0.16f, 1f, 0.3f, 1f))
                if (onAnimationEnd != null) {
                    animator.withEndAction { onAnimationEnd() }
                }
                animator.start()
            } else {
                selectedSurface.translationX = targetX
                onAnimationEnd?.invoke()
            }
        }
    }

    /** Fine-line, purpose-drawn navigation glyphs with a consistent optical weight. */
    private class NavigationGlyphDrawable(
        context: Context,
        private val destination: NavigationTab
    ) : Drawable() {
        private val density = context.resources.displayMetrics.density
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 0.9f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            val bounds = bounds
            val size = minOf(bounds.width(), bounds.height()).toFloat() * 0.78f
            val left = bounds.left + (bounds.width() - size) / 2f
            val top = bounds.top + (bounds.height() - size) / 2f
            canvas.save()
            canvas.translate(left, top)
            canvas.scale(size / 24f, size / 24f)
            when (destination) {
                NavigationTab.HOME -> drawHome(canvas)
                NavigationTab.SEARCH -> drawSearch(canvas)
                NavigationTab.ROOMS -> drawRooms(canvas)
                NavigationTab.YOU -> drawYou(canvas)
            }
            canvas.restore()
        }

        private fun drawHome(canvas: Canvas) {
            val path = Path().apply {
                moveTo(3.5f, 10.5f)
                lineTo(12f, 3.8f)
                lineTo(20.5f, 10.5f)
                moveTo(5.8f, 9.4f)
                lineTo(5.8f, 20.2f)
                lineTo(18.2f, 20.2f)
                lineTo(18.2f, 9.4f)
                moveTo(10f, 20.2f)
                lineTo(10f, 14.2f)
                lineTo(14f, 14.2f)
                lineTo(14f, 20.2f)
            }
            canvas.drawPath(path, stroke)
        }

        private fun drawSearch(canvas: Canvas) {
            canvas.drawCircle(10.5f, 10.5f, 6.4f, stroke)
            canvas.drawLine(15.3f, 15.3f, 20.8f, 20.8f, stroke)
        }

        private fun drawRooms(canvas: Canvas) {
            canvas.drawRoundRect(4.2f, 4.2f, 19.8f, 18f, 4f, 4f, stroke)
            val tail = Path().apply {
                moveTo(8f, 18f)
                lineTo(7f, 21f)
                lineTo(12f, 18f)
                moveTo(8f, 9.5f)
                lineTo(16f, 9.5f)
                moveTo(8f, 13f)
                lineTo(14f, 13f)
            }
            canvas.drawPath(tail, stroke)
        }

        private fun drawYou(canvas: Canvas) {
            canvas.drawCircle(12f, 8f, 3.2f, stroke)
            val shoulders = Path().apply {
                moveTo(4.2f, 20.5f)
                cubicTo(4.8f, 16.4f, 7.7f, 14.4f, 12f, 14.4f)
                cubicTo(16.3f, 14.4f, 19.2f, 16.4f, 19.8f, 20.5f)
            }
            canvas.drawPath(shoulders, stroke)
        }

        override fun setAlpha(alpha: Int) {
            stroke.alpha = alpha
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            stroke.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Android graphics API")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        override fun getIntrinsicWidth(): Int = (24 * density).toInt()
        override fun getIntrinsicHeight(): Int = (24 * density).toInt()
    }

    fun miniPlayer(
        context: Context,
        onTogglePlayback: () -> Unit,
        onRewindTen: () -> Unit,
        onForwardTen: () -> Unit,
        onPreviousTrack: () -> Unit,
        onNextTrack: () -> Unit,
        onAddToPlaylist: () -> Unit,
        onSeekStarted: () -> Unit,
        onSeekChanged: (Int) -> Unit,
        onSeekFinished: (Int) -> Unit
    ): MiniPlayerViews {
        // Locked outer capsule geometry: 86dp high. Keep all child rows inside this footprint.
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 28).toFloat()
                setColor(Color.rgb(6, 7, 8))
                setStroke(dp(context, 1), Color.argb(150, 218, 222, 226))
            }
            setPadding(dp(context, 9), dp(context, 6), dp(context, 9), dp(context, 6))
            clipToOutline = true
            clipChildren = true
            clipToPadding = true
        }
        val progress = SeekBar(context).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(Colors.foreground)
            thumbTintList = ColorStateList.valueOf(Colors.foreground)
            progressBackgroundTintList = ColorStateList.valueOf(Color.argb(75, 255, 255, 255))
            setPadding(dp(context, 8), 0, dp(context, 8), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) onSeekChanged(value)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { onSeekStarted() }
                override fun onStopTrackingTouch(seekBar: SeekBar?) { onSeekFinished(seekBar?.progress ?: 0) }
            })
        }
        val artwork = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(context, Colors.surface, 16)
            clipToOutline = true
            contentDescription = "Now playing artwork"
        }
        val title = text(context, "Nothing playing", 12f, Colors.foreground, bold = true, maxLines = 1).apply {
            includeFontPadding = false
        }
        val subtitle = text(context, "", 1f, Colors.muted, maxLines = 1).apply { visibility = View.GONE }
        val elapsed = text(context, "0:00", 9f, Colors.muted, maxLines = 1).apply {
            includeFontPadding = false
        }
        val duration = text(context, "0:00", 9f, Colors.muted, maxLines = 1).apply {
            includeFontPadding = false
        }
        val seekColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        seekColumn.addView(title, LinearLayout.LayoutParams(-1, dp(context, 14)))
        seekColumn.addView(progress, LinearLayout.LayoutParams(-1, dp(context, 14)))
        val times = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(elapsed, LinearLayout.LayoutParams(0, dp(context, 12), 1f))
            addView(duration, LinearLayout.LayoutParams(-2, dp(context, 12)))
        }
        seekColumn.addView(times, LinearLayout.LayoutParams(-1, dp(context, 12)))
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(artwork, LinearLayout.LayoutParams(dp(context, 38), dp(context, 38)))
        top.addView(seekColumn, LinearLayout.LayoutParams(0, dp(context, 42), 1f).apply {
            leftMargin = dp(context, 8)
        })
        panel.addView(top, LinearLayout.LayoutParams(-1, dp(context, 42)))

        fun controlButton(description: String, drawable: Drawable, click: () -> Unit, size: Int): ImageButton =
            ImageButton(context).apply {
                contentDescription = description
                background = RippleDrawable(
                    ColorStateList.valueOf(Color.argb(35, 255, 255, 255)),
                    rounded(context, Color.TRANSPARENT, 18),
                    null
                )
                setImageDrawable(drawable)
                setPadding(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener { click() }
                layoutParams = LinearLayout.LayoutParams(dp(context, size), dp(context, size))
            }
        // Lucide-inspired standard transport vectors (ISC license): consistent geometry and stroke.
        val previous = controlButton("Previous track", LucideTransportDrawable(context, "track-prev"), onPreviousTrack, 28)
        val rewind = controlButton("Rewind 10 seconds", SimpleGlyphDrawable(context, "rewind"), onRewindTen, 28)
        val playPause = controlButton("Play", LucideTransportDrawable(context, "play"), onTogglePlayback, 34).apply {
            isEnabled = false
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Colors.raised) }
            setPadding(0, 0, 0, 0)
        }
        val forward = controlButton("Forward 10 seconds", SimpleGlyphDrawable(context, "forward"), onForwardTen, 28)
        val next = controlButton("Next track", LucideTransportDrawable(context, "track-next"), onNextTrack, 28)
        val transport = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(previous, LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)))
            addView(rewind, LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)).apply { leftMargin = dp(context, 2) })
            addView(playPause, LinearLayout.LayoutParams(dp(context, 34), dp(context, 34)).apply {
                leftMargin = dp(context, 4)
                rightMargin = dp(context, 4)
            })
            addView(forward, LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)).apply { rightMargin = dp(context, 2) })
            addView(next, LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)))
        }
        val bottom = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(context, 30)).apply {
                topMargin = dp(context, 2)
            }
        }
        bottom.addView(transport, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        val playlist = controlButton(
            "Add current track to playlist",
            LucideTransportDrawable(context, "playlist"),
            onAddToPlaylist,
            28
        )
        bottom.addView(playlist, FrameLayout.LayoutParams(dp(context, 28), dp(context, 28), Gravity.END or Gravity.CENTER_VERTICAL))
        panel.addView(bottom, LinearLayout.LayoutParams(-1, dp(context, 30)).apply {
            topMargin = dp(context, 2)
        })
        return MiniPlayerViews(panel, progress, artwork, title, subtitle, playPause, rewind, forward, playlist, elapsed, duration)
    }

    fun setSaved(context: Context, button: ImageButton, saved: Boolean) {
        button.contentDescription = if (saved) "Remove from saved tracks" else "Save track"
        button.setImageDrawable(SimpleGlyphDrawable(context, if (saved) "bookmark-filled" else "bookmark-outline"))
        button.background = if (saved) rounded(context, Color.WHITE, 20) else RippleDrawable(
            ColorStateList.valueOf(Color.argb(35,255,255,255)), rounded(context, Color.TRANSPARENT,20), null
        )
    }

    /** Clean 24-grid vector transport glyphs, adapted from Lucide-style symbols. */
    private class LucideTransportDrawable(context: Context, private var glyph: String) : Drawable() {
        private val density = context.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Colors.foreground
            style = Paint.Style.STROKE
            strokeWidth = 2.0f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        override fun draw(canvas: Canvas) {
            val b = bounds
            val size = minOf(b.width(), b.height()).toFloat() * .76f
            val l = b.left + (b.width() - size) / 2f
            val t = b.top + (b.height() - size) / 2f
            canvas.save()
            canvas.translate(l, t)
            canvas.scale(size / 24f, size / 24f)
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) = canvas.drawLine(x1,y1,x2,y2,paint)
            fun triangle(points: Array<Pair<Float,Float>>) {
                val p=Path().apply { moveTo(points[0].first,points[0].second); lineTo(points[1].first,points[1].second); lineTo(points[2].first,points[2].second); close() }
                val fill=Paint(paint).apply { style=Paint.Style.FILL }
                canvas.drawPath(p,fill)
            }
            when(glyph) {
                "play" -> triangle(arrayOf(7f to 4f, 20f to 12f, 7f to 20f))
                "pause" -> { val p=Paint(paint).apply{style=Paint.Style.FILL}; canvas.drawRoundRect(6f,4f,10f,20f,1f,1f,p); canvas.drawRoundRect(14f,4f,18f,20f,1f,1f,p) }
                "track-prev" -> {
                    val p = Paint(paint).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
                    fun chevron(x: Float) { val q=Path().apply { moveTo(x+5f,5f); lineTo(x-3f,12f); lineTo(x+5f,19f) }; canvas.drawPath(q,p) }
                    chevron(11f); chevron(20f)
                }
                "track-next" -> {
                    val p = Paint(paint).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
                    fun chevron(x: Float) { val q=Path().apply { moveTo(x-5f,5f); lineTo(x+3f,12f); lineTo(x-5f,19f) }; canvas.drawPath(q,p) }
                    chevron(7f); chevron(16f)
                }
                "rewind" -> { line(5f,5f,5f,19f); triangle(arrayOf(18f to 5f,8f to 12f,18f to 19f)) }
                "forward" -> { line(19f,5f,19f,19f); triangle(arrayOf(6f to 5f,16f to 12f,6f to 19f)) }
                "playlist" -> { line(4f,6f,14f,6f); line(4f,11f,14f,11f); line(4f,16f,10f,16f); line(18f,12f,18f,20f); line(14f,16f,22f,16f) }
            }
            canvas.restore()
        }
        override fun setAlpha(alpha:Int){paint.alpha=alpha}
        override fun setColorFilter(colorFilter:android.graphics.ColorFilter?){paint.colorFilter=colorFilter}
        @Deprecated("Deprecated in Android graphics API") override fun getOpacity():Int=PixelFormat.TRANSLUCENT
        override fun getIntrinsicWidth():Int=(24*density).toInt()
        override fun getIntrinsicHeight():Int=(24*density).toInt()
    }

    private class SimpleGlyphDrawable(context: Context, private val glyph: String) : Drawable() {
        private val density = context.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Colors.foreground
            style = Paint.Style.FILL
            strokeWidth = 2f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (glyph == "rewind" || glyph == "forward") {
                val forward = glyph == "forward"
                val cx = b.left + w * .5f
                val cy = b.top + h * .5f
                val radius = minOf(w, h) * .39f
                val arcPaint = Paint(paint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 2.4f * density
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                val arcRect = android.graphics.RectF(cx - radius, cy - radius, cx + radius, cy + radius)
                canvas.drawArc(arcRect, if (forward) 42f else 138f, if (forward) 278f else -278f, false, arcPaint)
                val tipX = cx + radius * (if (forward) .72f else -.72f)
                val tipY = cy - radius * .69f
                val arrow = Path().apply {
                    if (forward) {
                        moveTo(tipX - 1f * density, tipY - 5f * density)
                        lineTo(tipX + 5f * density, tipY - 1f * density)
                        lineTo(tipX + 1f * density, tipY + 5f * density)
                    } else {
                        moveTo(tipX + 1f * density, tipY - 5f * density)
                        lineTo(tipX - 5f * density, tipY - 1f * density)
                        lineTo(tipX - 1f * density, tipY + 5f * density)
                    }
                }
                canvas.drawPath(arrow, arcPaint)
                val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = paint.color
                    style = Paint.Style.FILL
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                    textSize = minOf(w, h) * .29f
                }
                canvas.drawText("10", cx, cy + numberPaint.textSize * .34f, numberPaint)
            } else if (glyph == "playlist-add") {
                // Three clean queue lines plus a distinct add mark.
                val linePaint = Paint(paint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 2f * density
                    strokeCap = Paint.Cap.ROUND
                }
                val left = b.left + w * .12f
                val right = b.left + w * .58f
                for (fraction in listOf(.25f, .5f, .75f)) {
                    canvas.drawLine(left, b.top + h * fraction, right, b.top + h * fraction, linePaint)
                }
                val cx = b.left + w * .79f
                val cy = b.top + h * .5f
                canvas.drawLine(cx, cy - h * .22f, cx, cy + h * .22f, linePaint)
                canvas.drawLine(cx - w * .18f, cy, cx + w * .18f, cy, linePaint)
            }
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Android graphics API")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        override fun getIntrinsicWidth(): Int = (24 * density).toInt()
        override fun getIntrinsicHeight(): Int = (24 * density).toInt()
    }

    fun setPlaying(context: Context, button: ImageButton, playing: Boolean) {
        button.contentDescription = if (playing) "Pause" else "Play"
        button.setImageDrawable(LucideTransportDrawable(context, if (playing) "pause" else "play"))
        button.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Colors.raised) }
        button.setPadding(0, 0, 0, 0)
    }

    /** Small path-based vector glyph; avoids font-dependent play/pause characters. */
    private class PlaybackGlyphDrawable(
        context: Context,
        private val playing: Boolean
    ) : Drawable() {
        private val density = context.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Colors.foreground
            style = Paint.Style.FILL
        }

        override fun draw(canvas: Canvas) {
            val width = bounds.width().toFloat()
            val height = bounds.height().toFloat()
            val size = minOf(width, height) * 0.68f
            val left = bounds.left + (width - size) / 2f
            val top = bounds.top + (height - size) / 2f
            if (playing) {
                val barWidth = size * 0.24f
                val gap = size * 0.22f
                val radius = barWidth * 0.22f
                canvas.drawRoundRect(left, top, left + barWidth, top + size, radius, radius, paint)
                canvas.drawRoundRect(left + barWidth + gap, top, left + barWidth * 2 + gap, top + size, radius, radius, paint)
            } else {
                val path = Path().apply {
                    moveTo(left + size * 0.12f, top + size * 0.04f)
                    lineTo(left + size * 0.92f, top + size * 0.50f)
                    lineTo(left + size * 0.12f, top + size * 0.96f)
                    close()
                }
                canvas.drawPath(path, paint)
            }
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Android graphics API")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        override fun getIntrinsicWidth(): Int = (24 * density).toInt()
        override fun getIntrinsicHeight(): Int = (24 * density).toInt()
    }}
