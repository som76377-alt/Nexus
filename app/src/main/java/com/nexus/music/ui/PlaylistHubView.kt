package com.nexus.music.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.nexus.music.R

/** Playlist index. Persistence and playlist actions remain owned by LocalLibraryStore. */
class PlaylistHubView(
    context: Context,
    watchLaterCount: Int,
    playlists: List<Pair<String, Int>>,
    private val onOpen: (String) -> Unit,
    private val onCreate: () -> Unit,
    private val onBack: () -> Unit
) : LinearLayout(context) {
    private val ink = NexusDesignSystem.Palette.foreground
    private val muted = NexusDesignSystem.Palette.muted

    init {
        orientation = VERTICAL
        background = NexusDesignSystem.Materials.document(context)
        setPadding(dp(8), dp(8), dp(8), dp(12))

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = NexusDesignSystem.Materials.panel(context)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val back = iconButton(R.drawable.ic_nexus_back, "Back to Home", onBack)
        header.addView(back, LayoutParams(dp(42), dp(42)))
        header.addView(TextView(context).apply {
            text = "Playlists"
            textSize = 19f
            setTextColor(ink)
            typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
            setPadding(dp(7), 0, 0, 0)
        }, LayoutParams(0, -2, 1f))
        header.addView(iconButton(R.drawable.ic_nexus_add, "Create playlist", onCreate),
            LayoutParams(dp(42), dp(42)))
        addView(header, LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        addView(playlistRow("Watch Later", watchLaterCount), LayoutParams(-1, dp(58)).apply {
            bottomMargin = dp(5)
        })
        playlists.forEach { (name, count) ->
            addView(playlistRow(name, count), LayoutParams(-1, dp(58)).apply {
                bottomMargin = dp(5)
            })
        }
        if (watchLaterCount == 0 && playlists.isEmpty()) {
            addView(TextView(context).apply {
                text = "No playlists yet. Create one to keep tracks together."
                textSize = 13f
                setTextColor(muted)
                setPadding(dp(10), dp(14), dp(10), dp(14))
            })
        }
    }

    private fun iconButton(resource: Int, description: String, action: () -> Unit) =
        ImageButton(context).apply {
            setImageResource(resource)
            imageTintList = android.content.res.ColorStateList.valueOf(ink)
            contentDescription = description
            background = NexusDesignSystem.Materials.button(context)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setOnClickListener { action() }
        }

    private fun playlistRow(name: String, count: Int) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(9), 0, dp(10), 0)
        background = NexusDesignSystem.Materials.button(context)
        isClickable = true
        isFocusable = true
        contentDescription = "Open $name"
        setOnClickListener { onOpen(name) }

        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_nexus_playlist)
            imageTintList = android.content.res.ColorStateList.valueOf(ink)
        }, LayoutParams(dp(25), dp(25)))
        addView(TextView(context).apply {
            text = name
            textSize = 14f
            setTextColor(ink)
            typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
            setPadding(dp(9), 0, 0, 0)
        }, LayoutParams(0, -2, 1f))
        addView(TextView(context).apply {
            text = count.toString()
            textSize = 12f
            setTextColor(muted)
            gravity = Gravity.CENTER
            minWidth = dp(30)
        })
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
