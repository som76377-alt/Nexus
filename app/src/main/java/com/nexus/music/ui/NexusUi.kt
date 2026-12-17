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

    fun rounded(context: Context, color: Int, radiusDp: Int): Drawable =
        NexusDesignSystem.Materials.raised(context, color)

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
        background = NexusDesignSystem.Materials.button(context, primary)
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

    /** Classic four-destination command strip with crisp selected and pressed states. */
    class BottomNavigation internal constructor(
        context: Context,
        selected: NavigationTab,
        private val onHome: () -> Unit,
        private val onSearch: () -> Unit,
        private val onRoom: () -> Unit,
        private val onYou: () -> Unit
    ) : LinearLayout(context) {
        private val destinations = listOf(
            NavigationTab.HOME,
            NavigationTab.SEARCH,
            NavigationTab.ROOMS,
            NavigationTab.YOU
        )
        private val cells = LinkedHashMap<NavigationTab, LinearLayout>()
        private val labels = LinkedHashMap<NavigationTab, TextView>()
        private val icons = LinkedHashMap<NavigationTab, ImageView>()
        private var selectedDestination = selected

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            background = NexusDesignSystem.Materials.panel(context, NexusDesignSystem.Palette.panel)
            setPadding(dp(context, 3), dp(context, 2), dp(context, 3), dp(context, 2))
            background = NexusDesignSystem.Materials.panel(context, NexusDesignSystem.Palette.panel)
            destinations.forEach { destination ->
                val cell = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    minimumHeight = dp(context, 44)
                    setPadding(dp(context, 3), 0, dp(context, 3), 0)
                    setOnClickListener {
                        when (destination) {
                            NavigationTab.HOME -> onHome()
                            NavigationTab.SEARCH -> onSearch()
                            NavigationTab.ROOMS -> onRoom()
                            NavigationTab.YOU -> onYou()
                        }
                    }
                }
                val icon = ImageView(context).apply {
                    setImageResource(iconFor(destination))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LayoutParams(dp(context, 19), dp(context, 19))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val label = TextView(context).apply {
                    text = labelFor(destination)
                    textSize = 12f
                    includeFontPadding = false
                    maxLines = 1
                    setTextColor(Colors.foreground)
                    typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
                    setPadding(dp(context, 4), 0, 0, 0)
                }
                cell.addView(icon)
                cell.addView(label)
                cells[destination] = cell
                labels[destination] = label
                icons[destination] = icon
                addView(cell, LayoutParams(0, dp(context, 44), 1f).apply {
                    marginStart = dp(context, 2)
                    marginEnd = dp(context, 2)
                })
            }
            updateSelection()
        }

        fun setSelected(destination: NavigationTab) {
            if (selectedDestination == destination) return
            selectedDestination = destination
            updateSelection()
        }

        private fun updateSelection() {
            destinations.forEach { destination ->
                val selected = destination == selectedDestination
                cells[destination]?.apply {
                    background = if (selected) {
                        NexusDesignSystem.Materials.recessed(context, NexusDesignSystem.Palette.document)
                    } else {
                        NexusDesignSystem.Materials.button(context)
                    }
                    isSelected = selected
                    contentDescription = labelFor(destination) + if (selected) ", selected" else ""
                }
                labels[destination]?.setTextColor(Colors.foreground)
                icons[destination]?.setColorFilter(Colors.foreground)
            }
        }

        private fun iconFor(destination: NavigationTab): Int = when (destination) {
            NavigationTab.HOME -> R.drawable.ic_nexus_home
            NavigationTab.SEARCH -> R.drawable.ic_nexus_search
            NavigationTab.ROOMS -> R.drawable.ic_nexus_rooms
            NavigationTab.YOU -> R.drawable.ic_nexus_account
        }

        private fun labelFor(destination: NavigationTab): String = when (destination) {
            NavigationTab.HOME -> "Home"
            NavigationTab.SEARCH -> "Search"
            NavigationTab.ROOMS -> "Rooms"
            NavigationTab.YOU -> "You"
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
        // Compact framed transport strip: artwork and track details on the left,
        // real media-action vectors on the right, and one recessed scrub row below.
        val white = Colors.foreground
        val timeGrey = Colors.muted

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background = NexusDesignSystem.Materials.panel(context, NexusDesignSystem.Palette.panel)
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
                setColor(white)
                setSize(dp(context, 12), dp(context, 12))
            }
            progressTintList = ColorStateList.valueOf(white)
            thumbTintList = ColorStateList.valueOf(white)
            progressBackgroundTintList = ColorStateList.valueOf(NexusDesignSystem.Palette.edgeMid)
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
                cornerRadius = 0f
            }
            clipToOutline = true
            contentDescription = "Now playing artwork"
        }
        val artworkFrame = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Colors.surface)
                cornerRadius = 0f
                setStroke(dp(context, 1), NexusDesignSystem.Palette.edgeDark)
            }
            setPadding(dp(context, 1), dp(context, 1), dp(context, 1), dp(context, 1))
            clipToOutline = true
            addView(artwork, FrameLayout.LayoutParams(-1, -1))
        }

        val title = text(context, "Nothing playing", 14f, white, bold = true, maxLines = 1).apply {
            includeFontPadding = false
            ellipsize = TextUtils.TruncateAt.END
        }
        val subtitle = text(context, "", 11f, Colors.muted, maxLines = 1).apply {
            includeFontPadding = false
            ellipsize = TextUtils.TruncateAt.END
        }
        val elapsed = text(context, "0:00", 10f, timeGrey, maxLines = 1).apply {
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
            background = NexusDesignSystem.Materials.button(context)
            setImageResource(iconResource)
            imageTintList = ColorStateList.valueOf(Colors.foreground)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(0, 0, 0, 0)
            minimumWidth = dp(context, 48)
            minimumHeight = dp(context, 48)
            setOnClickListener { click() }
            layoutParams = LinearLayout.LayoutParams(dp(context, 44), dp(context, 44))
        }

        val playlist = iconButton(
            "Add current track to playlist",
            R.drawable.ic_mini_playlist_add_24,
            onAddToPlaylist
        )

        val trackInfo = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(-1, dp(context, 18)))
            addView(subtitle, LinearLayout.LayoutParams(-1, dp(context, 16)))
        }

        // Match the displayed 10-second seek vectors to the actions they trigger.
        val rewind = iconButton("Rewind 10 seconds", R.drawable.ic_mini_replay_10_24) {
            onRewindTen()
        }
        val playPause = iconButton("Play", R.drawable.ic_mini_play_arrow_24) {
            onTogglePlayback()
        }.apply {
            isEnabled = false
        }
        val forward = iconButton("Forward 10 seconds", R.drawable.ic_mini_forward_10_24) {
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
        button.setImageResource(if (saved) R.drawable.ic_nexus_bookmark_filled else R.drawable.ic_nexus_bookmark)
        button.imageTintList = ColorStateList.valueOf(Colors.foreground)
        button.background = NexusDesignSystem.Materials.button(context, primary = saved)
    }

    fun setPlaying(context: Context, button: ImageButton, playing: Boolean) {
        button.contentDescription = if (playing) "Pause" else "Play"
        button.setImageResource(
            if (playing) R.drawable.ic_mini_pause_24 else R.drawable.ic_mini_play_arrow_24
        )
        button.imageTintList = ColorStateList.valueOf(Colors.foreground)
        button.background = NexusDesignSystem.Materials.button(context)
        button.setPadding(0, 0, 0, 0)
    }

}
