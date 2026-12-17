package com.nexus.music.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import coil3.load
import com.nexus.music.R
import com.nexus.music.catalog.CatalogTrack
import com.nexus.music.playback.PlaybackSnapshot

/** Full-screen player arranged as a classic transport console. Playback stays Media3-owned. */
class NowPlayingView(
    context: Context,
    private val onClose: () -> Unit,
    private val onToggle: () -> Unit,
    private val onSeek: (Long) -> Unit
) : LinearLayout(context) {
    private val ink = NexusDesignSystem.Palette.foreground
    private val muted = NexusDesignSystem.Palette.muted
    private val artwork = ImageView(context)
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
        setPadding(dp(8), dp(8), dp(8), dp(12))
        background = NexusDesignSystem.Materials.document(context)

        val toolbar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = NexusDesignSystem.Materials.panel(context)
            setPadding(dp(4), dp(3), dp(7), dp(3))
        }
        toolbar.addView(iconButton(R.drawable.ic_nexus_back, "Close Now Playing") { onClose() },
            LayoutParams(dp(42), dp(42)))
        toolbar.addView(TextView(context).apply {
            text = "Now Playing"
            textSize = 18f
            setTextColor(ink)
            typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
            setPadding(dp(7), 0, 0, 0)
        }, LayoutParams(0, -2, 1f))
        addView(toolbar, LayoutParams(-1, -2))

        val artworkFrame = FrameLayout(context).apply {
            background = NexusDesignSystem.Materials.recessed(context, NexusDesignSystem.Palette.surface)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        artwork.apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Current track artwork"
            setBackgroundColor(NexusDesignSystem.Palette.surface)
        }
        artworkFrame.addView(artwork, FrameLayout.LayoutParams(-1, -1))
        addView(artworkFrame, LayoutParams(dp(224), dp(224)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(16)
        })

        title.apply {
            textSize = 21f
            setTextColor(ink)
            typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 2
            includeFontPadding = false
        }
        addView(title, LayoutParams(-1, -2).apply {
            topMargin = dp(12)
            leftMargin = dp(6)
            rightMargin = dp(6)
        })
        artist.apply {
            textSize = 13f
            setTextColor(muted)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        addView(artist, LayoutParams(-1, -2).apply { topMargin = dp(3) })

        val timeline = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = NexusDesignSystem.Materials.panel(context)
            setPadding(dp(7), 0, dp(7), 0)
        }
        elapsed.apply {
            textSize = 11f
            setTextColor(ink)
            typeface = NexusDesignSystem.Type.technical(context)
        }
        remaining.apply {
            textSize = 11f
            setTextColor(ink)
            typeface = NexusDesignSystem.Type.technical(context)
            gravity = Gravity.END
        }
        timeline.addView(elapsed, LayoutParams(dp(44), -2))
        seek.max = 1000
        seek.progressTintList = android.content.res.ColorStateList.valueOf(NexusDesignSystem.Palette.focus)
        seek.thumbTintList = android.content.res.ColorStateList.valueOf(ink)
        seek.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(NexusDesignSystem.Palette.edgeMid)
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
        timeline.addView(remaining, LayoutParams(dp(44), -2))
        addView(timeline, LayoutParams(-1, dp(46)).apply {
            topMargin = dp(12)
        })

        val controls = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            background = NexusDesignSystem.Materials.panel(context)
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        val back = iconButton(R.drawable.ic_nexus_rewind, "Seek backward 15 seconds") {
            if (durationMs > 0L) onSeek((lastPositionMs - 15_000L).coerceAtLeast(0L))
        }
        controls.addView(back, LayoutParams(dp(58), dp(52)))
        play.apply {
            background = NexusDesignSystem.Materials.button(context, primary = true)
            setImageResource(R.drawable.ic_mini_play_arrow_24)
            imageTintList = android.content.res.ColorStateList.valueOf(ink)
            contentDescription = "Play"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setOnClickListener { onToggle() }
        }
        controls.addView(play, LayoutParams(dp(66), dp(52)).apply {
            marginStart = dp(10)
            marginEnd = dp(10)
        })
        val forward = iconButton(R.drawable.ic_nexus_forward, "Seek forward 15 seconds") {
            if (durationMs > 0L) onSeek((lastPositionMs + 15_000L).coerceAtMost(durationMs))
        }
        controls.addView(forward, LayoutParams(dp(58), dp(52)))
        addView(controls, LayoutParams(-1, -2).apply { topMargin = dp(8) })

        queueSection.apply {
            orientation = VERTICAL
            visibility = GONE
            background = NexusDesignSystem.Materials.panel(context)
            setPadding(dp(8), dp(7), dp(8), dp(7))
        }
        addView(queueSection, LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun iconButton(resource: Int, description: String, action: () -> Unit) =
        ImageButton(context).apply {
            setImageResource(resource)
            imageTintList = android.content.res.ColorStateList.valueOf(ink)
            contentDescription = description
            background = NexusDesignSystem.Materials.button(context)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { action() }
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
        play.setImageResource(if (snapshot.playWhenReady) R.drawable.ic_mini_pause_24 else R.drawable.ic_mini_play_arrow_24)
        play.contentDescription = if (snapshot.playWhenReady) "Pause" else "Play"
    }

    /** Loads the real track thumbnail; no decorative or generated artwork is substituted. */
    fun setArtwork(url: String?) {
        if (url.isNullOrBlank()) artwork.setImageDrawable(null) else artwork.load(url)
    }

    /** Updates the next three queue entries without changing transport ownership. */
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
            text = if (playlistTitle.isNullOrBlank()) "Up Next" else "Up Next · $playlistTitle"
            textSize = 13f
            setTextColor(ink)
            typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
            setPadding(0, 0, 0, dp(4))
        })
        next.forEachIndexed { index, track ->
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            row.addView(TextView(context).apply {
                text = "%02d".format(index + 1)
                textSize = 11f
                typeface = NexusDesignSystem.Type.technical(context)
                setTextColor(muted)
            }, LayoutParams(dp(28), -2))
            val detail = LinearLayout(context).apply { orientation = VERTICAL }
            detail.addView(TextView(context).apply {
                text = track.title.ifBlank { "Untitled track" }
                textSize = 12f
                setTextColor(ink)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            track.artist?.takeIf(String::isNotBlank)?.let { name ->
                detail.addView(TextView(context).apply {
                    text = name
                    textSize = 11f
                    setTextColor(muted)
                    maxLines = 1
                })
            }
            row.addView(detail, LayoutParams(0, -2, 1f))
            queueSection.addView(row, LayoutParams(-1, dp(36)))
        }
        queueSection.visibility = VISIBLE
    }

    private fun clock(ms: Long): String {
        val seconds = ms.coerceAtLeast(0L) / 1000L
        return String.format("%d:%02d", seconds / 60L, seconds % 60L)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
