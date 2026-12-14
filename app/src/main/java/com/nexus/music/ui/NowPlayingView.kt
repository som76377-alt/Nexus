package com.nexus.music.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.nexus.music.catalog.CatalogTrack
import com.nexus.music.playback.PlaybackSnapshot
import kotlin.math.abs
import kotlin.math.sin

/** Compact Now Playing screen with a lightweight waveform and the active playlist sequence. */
class NowPlayingView(
    context: Context,
    private val onClose: () -> Unit,
    private val onToggle: () -> Unit,
    private val onSeek: (Long) -> Unit
) : LinearLayout(context) {
    private val ink = NexusDesignSystem.Palette.foreground
    private val muted = NexusDesignSystem.Palette.muted
    private val waveform = WaveformView(context)
    private val title = TextView(context)
    private val artist = TextView(context)
    private val elapsed = TextView(context)
    private val remaining = TextView(context)
    private val seek = SeekBar(context)
    private val play = ImageButton(context)
    private val queueSection = LinearLayout(context)
    private var durationMs = 0L
    private var isSeeking = false
    private var lastPositionMs = 0L
    private var upcoming: List<CatalogTrack> = emptyList()

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(12), dp(24), dp(18))
        background = MaterialSurface.background(context, MaterialSurface.Role.CANVAS)

        val top = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val close = button("⌄", 28f, ink).apply {
            contentDescription = "Close Now Playing"
            setOnClickListener { onClose() }
        }
        top.addView(close, LayoutParams(dp(52), dp(44)))
        top.addView(text("Now playing", 14f, muted, false), LayoutParams(0, -2, 1f))
        addView(top, LayoutParams(-1, dp(48)))

        waveform.background = GradientDrawable().apply {
            setColor(NexusDesignSystem.Palette.surface)
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), 0x24ffffff)
        }
        addView(waveform, LayoutParams(-1, dp(112)).apply { topMargin = dp(4) })

        title.apply {
            textSize = 25f
            setTextColor(ink)
            typeface = NexusDesignSystem.Type.display(context)
            gravity = Gravity.CENTER
            maxLines = 2
        }
        addView(title, LayoutParams(-1, -2).apply { topMargin = dp(12) })
        artist.apply {
            textSize = 14f
            setTextColor(muted)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        addView(artist, LayoutParams(-1, -2).apply { topMargin = dp(4) })

        val timeline = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        elapsed.apply { textSize = 11f; setTextColor(muted); typeface = Typeface.MONOSPACE }
        remaining.apply { textSize = 11f; setTextColor(muted); typeface = Typeface.MONOSPACE; gravity = Gravity.END }
        timeline.addView(elapsed, LayoutParams(dp(48), -2))
        seek.max = 1000
        seek.progressTintList = android.content.res.ColorStateList.valueOf(muted)
        seek.thumbTintList = android.content.res.ColorStateList.valueOf(muted)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                if (fromUser) isSeeking = true
            }
            override fun onStartTrackingTouch(bar: SeekBar?) { isSeeking = true }
            override fun onStopTrackingTouch(bar: SeekBar?) {
                if (durationMs > 0L) onSeek(durationMs * (bar?.progress ?: 0) / 1000L)
                isSeeking = false
            }
        })
        timeline.addView(seek, LayoutParams(0, dp(44), 1f))
        timeline.addView(remaining, LayoutParams(dp(48), -2))
        addView(timeline, LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })

        val controls = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
        }
        val back = button("−15", 14f, ink).apply {
            contentDescription = "Seek backward 15 seconds"
        }
        controls.addView(back, LayoutParams(dp(64), dp(60)))
        play.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(NexusDesignSystem.Palette.metal)
            }
            setImageDrawable(TransportGlyph(false))
            contentDescription = "Play"
            setOnClickListener { onToggle() }
        }
        controls.addView(play, LayoutParams(dp(72), dp(72)).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
        })
        val forward = button("+15", 14f, ink).apply {
            contentDescription = "Seek forward 15 seconds"
        }
        controls.addView(forward, LayoutParams(dp(64), dp(60)))
        addView(controls, LayoutParams(-1, dp(78)).apply { topMargin = dp(4) })
        back.setOnClickListener {
            if (durationMs > 0L) onSeek((lastPositionMs - 15_000L).coerceAtLeast(0L))
        }
        forward.setOnClickListener {
            if (durationMs > 0L) onSeek((lastPositionMs + 15_000L).coerceAtMost(durationMs))
        }

        queueSection.apply {
            orientation = VERTICAL
            visibility = GONE
            setPadding(dp(2), dp(4), dp(2), 0)
        }
        addView(queueSection, LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    fun render(snapshot: PlaybackSnapshot) {
        title.text = snapshot.title.ifBlank { "Nothing playing" }
        artist.text = snapshot.artist.ifBlank { "No track selected" }
        durationMs = snapshot.durationMs
        lastPositionMs = snapshot.positionMs
        elapsed.text = clock(snapshot.positionMs)
        remaining.text = if (durationMs > 0L) {
            "−${clock((durationMs - snapshot.positionMs).coerceAtLeast(0L))}"
        } else "—:—"
        if (!isSeeking) {
            seek.progress = if (durationMs > 0L) {
                ((snapshot.positionMs * 1000L) / durationMs).toInt().coerceIn(0, 1000)
            } else 0
        }
        seek.isEnabled = durationMs > 0L
        play.setImageDrawable(TransportGlyph(snapshot.playWhenReady))
        play.contentDescription = if (snapshot.playWhenReady) "Pause" else "Play"
        waveform.setPlaying(snapshot.title.isNotBlank() && snapshot.playWhenReady)
    }

    /** Album artwork is deliberately omitted from the compact waveform player. */
    @Suppress("UNUSED_PARAMETER")
    fun setArtwork(url: String?) = Unit

    /** Updates the visible sequence without changing the fixed layout of the mini-player. */
    fun setQueue(playlistTitle: String?, tracks: List<CatalogTrack>) {
        val next = tracks.filter { it.url.isNotBlank() }.distinctBy { it.url }.take(3)
        if (playlistTitle == null && next.isEmpty()) {
            upcoming = emptyList()
            queueSection.visibility = GONE
            return
        }
        if (upcoming == next && queueSection.childCount > 0) return
        upcoming = next
        queueSection.removeAllViews()
        queueSection.addView(TextView(context).apply {
            text = if (playlistTitle.isNullOrBlank()) "UP NEXT" else "UP NEXT · ${playlistTitle.uppercase()}"
            textSize = 10f
            letterSpacing = 0.12f
            setTextColor(muted)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(2), 0, dp(5))
        })
        next.forEachIndexed { index, track ->
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(5), dp(8), dp(5))
            }
            row.addView(TextView(context).apply {
                text = "%02d".format(index + 1)
                textSize = 10f
                typeface = Typeface.MONOSPACE
                setTextColor(muted)
            }, LayoutParams(dp(28), -2))
            val detail = LinearLayout(context).apply {
                orientation = VERTICAL
                addView(TextView(context).apply {
                    text = track.title.ifBlank { "Untitled track" }
                    textSize = 12f
                    setTextColor(ink)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                track.artist?.takeIf(String::isNotBlank)?.let { name ->
                    addView(TextView(context).apply {
                        text = name
                        textSize = 10f
                        setTextColor(muted)
                        maxLines = 1
                    })
                }
            }
            row.addView(detail, LayoutParams(0, -2, 1f))
            queueSection.addView(row, LayoutParams(-1, dp(38)))
        }
        queueSection.visibility = VISIBLE
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this) waveform.setVisible(visibility == VISIBLE)
    }

    override fun onDetachedFromWindow() {
        waveform.setVisible(false)
        super.onDetachedFromWindow()
    }

    private fun button(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        isClickable = true
        isFocusable = true
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun clock(ms: Long): String {
        val seconds = ms.coerceAtLeast(0L) / 1000L
        return String.format("%d:%02d", seconds / 60L, seconds % 60L)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private class WaveformView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = NexusDesignSystem.Palette.muted
            style = Paint.Style.FILL
        }
        private var playing = false
        private var visible = false
        private var phase = 0f
        private val animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
            duration = 1_350L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
        }

        fun setPlaying(value: Boolean) {
            playing = value
            updateAnimation()
            invalidate()
        }

        fun setVisible(value: Boolean) {
            visible = value
            updateAnimation()
        }

        private fun updateAnimation() {
            if (playing && visible && animator.isStarted.not()) animator.start()
            else if ((!playing || !visible) && animator.isStarted) animator.cancel()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val count = 23
            val gap = 5f * density
            val usable = width - paddingLeft - paddingRight
            val barWidth = ((usable - gap * (count - 1)) / count).coerceAtLeast(1f)
            val total = count * barWidth + (count - 1) * gap
            val left = (width - total) / 2f
            val mid = height / 2f
            val maxHalf = height * 0.37f
            for (index in 0 until count) {
                val base = 0.18f + 0.82f * abs(sin(index * 0.61f + 0.35f)).toFloat()
                val pulse = if (playing && visible) {
                    0.28f + 0.72f * abs(sin(phase + index * 0.48f)).toFloat()
                } else 0.42f + base * 0.26f
                val half = (maxHalf * base * pulse).coerceAtLeast(3f * density)
                val x = left + index * (barWidth + gap)
                canvas.drawRoundRect(
                    x, mid - half, x + barWidth, mid + half,
                    barWidth / 2f, barWidth / 2f, paint
                )
            }
        }
    }

    private class TransportGlyph(private val playing: Boolean) : android.graphics.drawable.Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = NexusDesignSystem.Palette.metalForeground
        }
        override fun draw(canvas: Canvas) {
            val bounds = bounds
            val size = minOf(bounds.width(), bounds.height()) * 0.38f
            val left = bounds.centerX() - size / 2f
            val top = bounds.centerY() - size / 2f
            if (playing) {
                canvas.drawRoundRect(left, top, left + size * 0.3f, top + size, size * 0.08f, size * 0.08f, paint)
                canvas.drawRoundRect(left + size * 0.65f, top, left + size, top + size, size * 0.08f, size * 0.08f, paint)
            } else {
                val path = Path().apply {
                    moveTo(left, top)
                    lineTo(left + size, bounds.centerY().toFloat())
                    lineTo(left, top + size)
                    close()
                }
                canvas.drawPath(path, paint)
            }
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Android graphics API")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }
}
