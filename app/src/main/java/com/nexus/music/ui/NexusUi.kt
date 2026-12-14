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
import com.nexus.music.R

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
        setShadowLayer(dp(context, 1).toFloat(), 0f, dp(context, 1).toFloat(), if (color == Color.WHITE) Color.argb(160, 0, 38, 76) else Color.argb(110, 255, 255, 255))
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
        setTextColor(if (primary) Colors.accentForeground else Colors.foreground)
        setShadowLayer(dp(context, 1).toFloat(), 0f, dp(context, 1).toFloat(), if (primary) Color.argb(165, 0, 42, 76) else Color.argb(115, 255, 255, 255))
        typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
        background = NexusDesignSystem.Materials.button(context, primary, NexusDesignSystem.Shape.control)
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
        private val iconButtons = LinkedHashMap<NavigationTab, LinearLayout>()
        private val iconRow = LinearLayout(context)
        private var selectedDestination = selected

        init {
            background = NexusDesignSystem.Materials.panel(context, NexusUi.Spacing.navigationHeight / 2)
            setPadding(NexusUi.dp(context, 5), NexusUi.dp(context, 5), NexusUi.dp(context, 5), NexusUi.dp(context, 5))
            clipChildren = true
            clipToPadding = true
            contentDescription = "Main navigation"

            selectedSurface.background = NexusDesignSystem.Materials.button(
                context, primary = true, radiusDp = (NexusUi.Spacing.navigationHeight - 10) / 2
            )
            addView(
                selectedSurface,
                LayoutParams(0, LayoutParams.MATCH_PARENT, Gravity.TOP or Gravity.START)
            )

            iconRow.orientation = LinearLayout.HORIZONTAL
            iconRow.gravity = Gravity.CENTER
            addView(iconRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            destinations.forEach { destination ->
                val (labelText, iconResource) = when (destination) {
                    NavigationTab.HOME -> "Home" to R.drawable.oxygen_user_home
                    NavigationTab.SEARCH -> "Search" to R.drawable.oxygen_edit_find
                    NavigationTab.ROOMS -> "Rooms" to R.drawable.oxygen_kopete
                    NavigationTab.YOU -> "You" to R.drawable.oxygen_user_identity
                }
                val button = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(NexusUi.dp(context, 2), 0, NexusUi.dp(context, 2), 0)
                    isFocusable = true
                    isClickable = true
                    background = RippleDrawable(
                        ColorStateList.valueOf(Color.argb(40, 255, 255, 255)),
                        null,
                        GradientDrawable().apply {
                            setColor(Color.WHITE)
                            cornerRadius = NexusUi.dp(context, 18).toFloat()
                        }
                    )
                    addView(ImageView(context).apply {
                        setImageResource(iconResource)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        contentDescription = null
                    }, LinearLayout.LayoutParams(NexusUi.dp(context, 25), NexusUi.dp(context, 25)))
                    addView(TextView(context).apply {
                        text = labelText
                        textSize = 9.5f
                        typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setPadding(0, NexusUi.dp(context, 1), 0, 0)
                    }, LinearLayout.LayoutParams(-2, NexusUi.dp(context, 14)))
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
                (button.getChildAt(1) as? TextView)?.apply {
                    setTextColor(if (selected) Color.WHITE else Colors.foreground)
                    setShadowLayer(
                        NexusUi.dp(context, 1).toFloat(),
                        0f,
                        NexusUi.dp(context, 1).toFloat(),
                        if (selected) Color.argb(150, 0, 45, 90) else Color.argb(120, 255, 255, 255)
                    )
                }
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
        // Compact horizontal capsule: artwork and track details on the left, three
        // reference-style transport glyphs on the right, and one scrub row below.
        val ink = Colors.foreground
        val timeGrey = Colors.muted

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background = NexusDesignSystem.Materials.panel(context, 22)
            setPadding(dp(context, 9), dp(context, 4), dp(context, 9), dp(context, 4))
            clipToOutline = true
            clipChildren = true
            clipToPadding = true
        }

        val progress = SeekBar(context).apply {
            max = 1000
            background = null
            setPadding(dp(context, 7), 0, dp(context, 5), 0)
            minimumHeight = dp(context, 22)
            splitTrack = false
            thumbOffset = dp(context, 6)
            thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Colors.accent)
                setSize(dp(context, 12), dp(context, 12))
            }
            progressTintList = ColorStateList.valueOf(Colors.accent)
            thumbTintList = ColorStateList.valueOf(Colors.accent)
            progressBackgroundTintList = ColorStateList.valueOf(Color.argb(100, 52, 135, 169))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) onSeekChanged(value)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    onSeekStarted()
                }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    onSeekFinished(seekBar?.progress ?: 0)
                }
            })
        }

        val artwork = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Colors.surface)
                cornerRadius = dp(context, 13).toFloat()
            }
            clipToOutline = true
            contentDescription = "Now playing artwork"
        }
        val artworkFrame = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Colors.raised)
                cornerRadius = dp(context, 14).toFloat()
                setStroke(dp(context, 1), Color.argb(225, 255, 255, 255))
            }
            setPadding(dp(context, 1), dp(context, 1), dp(context, 1), dp(context, 1))
            clipToOutline = true
            addView(artwork, FrameLayout.LayoutParams(-1, -1))
        }

        val title = text(context, "Nothing playing", 14f, ink, bold = true, maxLines = 1).apply {
            includeFontPadding = false
            ellipsize = TextUtils.TruncateAt.END
        }
        val subtitle = text(context, "", 11f, Colors.muted, maxLines = 1).apply {
            includeFontPadding = false
            ellipsize = TextUtils.TruncateAt.END
        }
        val elapsed = text(context, "0:00", 9.5f, timeGrey, maxLines = 1).apply {
            includeFontPadding = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        val duration = text(context, "0:00", 9.5f, timeGrey, maxLines = 1).apply {
            includeFontPadding = false
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }

        fun iconButton(
            description: String,
            iconResource: Int,
            click: () -> Unit
        ): ImageButton = ImageButton(context).apply {
            contentDescription = description
            background = RippleDrawable(
                ColorStateList.valueOf(Color.argb(55, 0, 115, 171)),
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(context, 10).toFloat()
                    setColor(Color.TRANSPARENT)
                },
                null
            )
            setImageResource(iconResource)
            imageTintList = null
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(0, 0, 0, 0)
            minimumWidth = dp(context, 48)
            minimumHeight = dp(context, 48)
            setOnClickListener { click() }
            layoutParams = LinearLayout.LayoutParams(dp(context, 44), dp(context, 44))
        }

        val playlist = iconButton(
            "Add current track to playlist",
            R.drawable.oxygen_folder_music,
            onAddToPlaylist
        )

        val trackInfo = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(-1, dp(context, 18)))
            addView(subtitle, LinearLayout.LayoutParams(-1, dp(context, 16)))
        }

        // These are the solid media transport shapes from the Android notification reference.
        // Their actions remain the requested ±10-second seeks, not track changes.
        val rewind = iconButton("Rewind 10 seconds", R.drawable.oxygen_media_skip_backward) {
            onRewindTen()
        }
        val playPause = iconButton("Play", R.drawable.oxygen_media_playback_start) {
            onTogglePlayback()
        }.apply {
            isEnabled = false
        }
        val forward = iconButton("Forward 10 seconds", R.drawable.oxygen_media_skip_forward) {
            onForwardTen()
        }

        val playbackActions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(rewind, LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)).apply {
                marginEnd = dp(context, 3)
            })
            addView(playPause, LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)).apply {
                marginEnd = dp(context, 4)
            })
            addView(forward, LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            addView(artworkFrame, LinearLayout.LayoutParams(dp(context, 42), dp(context, 42)))
            addView(trackInfo, LinearLayout.LayoutParams(0, dp(context, 40), 1f).apply {
                marginStart = dp(context, 8)
                marginEnd = dp(context, 4)
            })
            addView(playbackActions, LinearLayout.LayoutParams(-2, dp(context, 48)))
        }
        panel.addView(topRow, LinearLayout.LayoutParams(-1, dp(context, 48)))

        // One continuous scrub line with elapsed and total time at its ends, as in the sketch.
        val seekRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(elapsed, LinearLayout.LayoutParams(dp(context, 34), dp(context, 24)))
            addView(progress, LinearLayout.LayoutParams(0, dp(context, 24), 1f).apply {
                marginStart = dp(context, 4)
                marginEnd = dp(context, 4)
            })
            addView(duration, LinearLayout.LayoutParams(dp(context, 36), dp(context, 24)))
        }
        panel.addView(seekRow, LinearLayout.LayoutParams(-1, dp(context, 24)).apply {
            topMargin = dp(context, 2)
        })

        // The playlist view remains available to existing Activity state, but intentionally
        // stays out of this three-control sketch-matched capsule.
        return MiniPlayerViews(
            panel, progress, artwork, title, subtitle, playPause,
            rewind, forward, playlist, elapsed, duration
        )
    }

    fun setSaved(context: Context, button: ImageButton, saved: Boolean) {
        button.contentDescription = if (saved) "Remove from saved tracks" else "Save track"
        button.setImageDrawable(SimpleGlyphDrawable(context, if (saved) "bookmark-filled" else "bookmark-outline"))
        button.background = if (saved) {
            NexusDesignSystem.Materials.button(context, primary = true, radiusDp = 20)
        } else {
            RippleDrawable(
                ColorStateList.valueOf(Color.argb(45, 0, 118, 174)),
                NexusDesignSystem.Materials.control(context, 20),
                null
            )
        }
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
        button.setImageResource(
            if (playing) R.drawable.oxygen_media_playback_pause else R.drawable.oxygen_media_playback_start
        )
        // Keep the original full-colour desktop-era Oxygen artwork.
        button.imageTintList = null
        button.setPadding(0, 0, 0, 0)
    }

}
