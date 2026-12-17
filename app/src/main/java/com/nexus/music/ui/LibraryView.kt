package com.nexus.music.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import coil3.load
import com.nexus.music.R
import com.nexus.music.catalog.CatalogTrack
import com.nexus.music.CatalogFormatting

/** Track-list presentation shared by History, Watch Later and individual playlists. */
class LibraryView(
    context: Context,
    title: String,
    tracks: List<CatalogTrack>,
    private val onPlay: (CatalogTrack) -> Unit,
    private val onRemove: ((CatalogTrack) -> Unit)?,
    private val onBack: () -> Unit,
    private val onMore: ((View, CatalogTrack) -> Unit)? = null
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
        header.addView(iconButton(R.drawable.ic_nexus_back, "Back to Home", onBack),
            LayoutParams(dp(42), dp(42)))
        header.addView(TextView(context).apply {
            text = title
            textSize = 19f
            setTextColor(ink)
            typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
            setPadding(dp(7), 0, 0, 0)
        }, LayoutParams(0, -2, 1f))
        addView(header, LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        if (tracks.isEmpty()) {
            addView(NexusDesignSystem.Materials.recessed(context, NexusDesignSystem.Palette.document).let { surface ->
                TextView(context).apply {
                    text = when (title) {
                        "History" -> "Tracks you play will appear here."
                        "Watch later", "Watch Later" -> "Nothing saved to Watch Later yet."
                        else -> "This list is empty."
                    }
                    textSize = 13f
                    setTextColor(muted)
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(12), dp(10), dp(12))
                    background = surface
                }
            }, LayoutParams(-1, -2))
        } else {
            tracks.forEachIndexed { index, item ->
                addView(trackRow(item, onRemove), LayoutParams(-1, -2).apply {
                    bottomMargin = dp(if (index == tracks.lastIndex) 0 else 4)
                })
            }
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

    private fun trackRow(track: CatalogTrack, remove: ((CatalogTrack) -> Unit)?): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(7), dp(6), dp(5), dp(6))
            background = NexusDesignSystem.Materials.panel(context)
            isClickable = true
            isFocusable = true
            setOnClickListener { onPlay(track) }
            contentDescription = "Play ${track.title}"
        }
        val art = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = NexusDesignSystem.Materials.recessed(context, NexusDesignSystem.Palette.surface)
            clipToOutline = true
            contentDescription = "Artwork for ${track.title}"
        }
        track.thumbnailUrl?.let { art.load(it) }
        row.addView(art, LayoutParams(dp(52), dp(52)))

        val labels = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(9), 0, dp(5), 0)
        }
        labels.addView(TextView(context).apply {
            text = track.title.ifBlank { "Untitled" }
            textSize = 14f
            setTextColor(ink)
            typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
            maxLines = 2
        })
        labels.addView(TextView(context).apply {
            text = buildString {
                append(track.artist ?: "Unknown artist")
                track.durationSeconds?.let { append(" · ").append(CatalogFormatting.duration(it)) }
            }
            textSize = 12f
            setTextColor(muted)
            maxLines = 1
            setPadding(0, dp(3), 0, 0)
        })
        row.addView(labels, LayoutParams(0, -2, 1f))

        if (remove != null) {
            row.addView(iconButton(R.drawable.ic_nexus_close, "Remove ${track.title}") { remove(track) },
                LayoutParams(dp(40), dp(44)))
        }
        if (onMore != null) {
            row.addView(iconButton(R.drawable.ic_nexus_more, "More actions for ${track.title}") {
                onMore.invoke(this, track)
            }, LayoutParams(dp(40), dp(44)))
        }
        return row
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
