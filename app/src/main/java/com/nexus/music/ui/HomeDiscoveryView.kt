package com.nexus.music.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.nexus.music.R
import com.nexus.music.catalog.YoutubeSearchScope

data class HomeDiscoveryCategory(
    val id: String,
    val label: String,
    val query: String,
    val scope: YoutubeSearchScope,
    val subtitle: String = "A hand-picked lane",
    val startColor: Int = Color.rgb(62, 79, 104),
    val endColor: Int = Color.rgb(89, 117, 145)
)

data class HomeDiscoveryGroup(
    val title: String,
    val categories: List<HomeDiscoveryCategory>,
    val id: String = title
)

/**
 * Home screen for the classic desktop-editor direction.
 * It keeps the existing History, Playlists, preset and mix actions; only presentation changes.
 */
class HomeDiscoveryView(
    context: Context,
    private val onHistory: () -> Unit,
    private val onPlaylists: () -> Unit,
    dailyCount: Int,
    weeklyCount: Int,
    private val onDailyMix: () -> Unit,
    private val onWeeklyMix: () -> Unit,
    private val onBlend: () -> Unit,
    categories: List<HomeDiscoveryCategory>,
    private val onCategorySelected: (HomeDiscoveryCategory) -> Unit
) : LinearLayout(context) {
    private val ink = NexusDesignSystem.Palette.foreground
    private val muted = NexusDesignSystem.Palette.muted
    private val bold = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
    private val dailySubtitle = TextView(context)
    private val weeklySubtitle = TextView(context)
    private var dailyCard: View? = null
    private var weeklyCard: View? = null

    init {
        orientation = VERTICAL
        setPadding(dp(2), dp(2), dp(2), dp(18))

        val heading = LinearLayout(context).apply {
            orientation = VERTICAL
            background = NexusDesignSystem.Materials.panel(context)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        heading.addView(TextView(context).apply {
            text = "Music library"
            textSize = 20f
            setTextColor(ink)
            typeface = bold
            includeFontPadding = false
        })
        heading.addView(TextView(context).apply {
            text = "Recently played music and personal mixes"
            textSize = 12f
            setTextColor(muted)
            setPadding(0, dp(3), 0, 0)
        })
        addView(heading, LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val shortcuts = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        shortcuts.addView(shortcut("History", "Recent listens", R.drawable.ic_nexus_history, onHistory),
            LayoutParams(0, dp(58), 1f).apply { marginEnd = dp(6) })
        shortcuts.addView(shortcut("Playlists", "Your collections", R.drawable.ic_nexus_playlist, onPlaylists),
            LayoutParams(0, dp(58), 1f))
        addView(shortcuts, LayoutParams(-1, -2))

        addSectionHeading("Genres and activities", "Choose a preset to start a related mix")
        categories.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            pair.forEachIndexed { index, category ->
                row.addView(presetCard(category), LayoutParams(0, dp(76), 1f).apply {
                    if (index == 0) marginEnd = dp(6)
                })
            }
            if (pair.size == 1) row.addView(View(context), LayoutParams(0, dp(76), 1f))
            addView(row, LayoutParams(-1, dp(76)).apply { bottomMargin = dp(6) })
        }

        addSectionHeading("Your mixes", "Made from your listening history")
        val mixScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(1), dp(5), dp(3))
        }
        val mixRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        dailyCard = mixCard(
            "Daily Mood Playlist", "Last 24 hours", countText("day", dailyCount),
            Color.rgb(145, 76, 91), dailySubtitle, onDailyMix
        )
        mixRow.addView(dailyCard, LayoutParams(dp(196), dp(92)).apply { marginEnd = dp(7) })
        weeklyCard = mixCard(
            "Weekly Playlist", "Last 7 days", countText("week", weeklyCount),
            Color.rgb(54, 105, 135), weeklySubtitle, onWeeklyMix
        )
        mixRow.addView(weeklyCard, LayoutParams(dp(196), dp(92)).apply { marginEnd = dp(7) })
        mixRow.addView(
            mixCard(
                "Blend Playlist", "Shared room listens",
                "Tracks heard together in your room",
                Color.rgb(105, 78, 132), null, onBlend
            ),
            LayoutParams(dp(196), dp(92))
        )
        mixScroll.addView(mixRow)
        addView(mixScroll, LayoutParams(-1, dp(98)))
        updateMixCounts(dailyCount, weeklyCount)
    }

    fun updateMixCounts(dailyCount: Int, weeklyCount: Int) {
        dailySubtitle.text = countText("day", dailyCount)
        weeklySubtitle.text = countText("week", weeklyCount)
        dailyCard?.visibility = if (dailyCount > 0) View.VISIBLE else View.GONE
        weeklyCard?.visibility = if (weeklyCount > 0) View.VISIBLE else View.GONE
    }

    private fun shortcut(title: String, detail: String, iconResource: Int, action: () -> Unit) =
        LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(6), dp(5))
            background = NexusDesignSystem.Materials.button(context)
            isClickable = true
            isFocusable = true
            contentDescription = title
            setOnClickListener { action() }
            addView(ImageView(context).apply {
                setImageResource(iconResource)
                imageTintList = android.content.res.ColorStateList.valueOf(ink)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LayoutParams(dp(28), dp(28)))
            val labels = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(7), 0, 0, 0)
            }
            labels.addView(TextView(context).apply {
                text = title
                textSize = 14f
                setTextColor(ink)
                typeface = bold
                includeFontPadding = false
            })
            labels.addView(TextView(context).apply {
                text = detail
                textSize = 11f
                setTextColor(muted)
                maxLines = 1
            })
            addView(labels, LayoutParams(0, -2, 1f))
        }

    private fun addSectionHeading(title: String, subtitle: String) {
        addView(TextView(context).apply {
            text = title
            textSize = 15f
            setTextColor(ink)
            typeface = bold
            includeFontPadding = false
            setPadding(dp(2), dp(14), 0, dp(2))
        }, LayoutParams(-1, -2))
        addView(TextView(context).apply {
            text = subtitle
            textSize = 12f
            setTextColor(muted)
            setPadding(dp(2), 0, 0, dp(7))
        }, LayoutParams(-1, -2))
    }

    private fun countText(period: String, count: Int): String =
        if (count <= 0) "Waiting for your $period listens"
        else "$count tracks from your $period"

    private fun presetCard(category: HomeDiscoveryCategory) =
        LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(5), dp(7), dp(5))
            background = NexusDesignSystem.Materials.button(context)
            isClickable = true
            isFocusable = true
            contentDescription = "Play ${category.label} mix"
            setOnClickListener { onCategorySelected(category) }

            val accent = View(context).apply {
                setBackgroundColor(category.startColor)
            }
            addView(accent, LayoutParams(dp(5), -1).apply { marginEnd = dp(7) })
            val labels = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            labels.addView(TextView(context).apply {
                text = category.label
                textSize = 13.5f
                setTextColor(ink)
                typeface = bold
                maxLines = 1
                includeFontPadding = false
            })
            labels.addView(TextView(context).apply {
                text = category.subtitle
                textSize = 11f
                setTextColor(muted)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            })
            addView(labels, LayoutParams(0, -2, 1f))
        }

    private fun mixCard(
        title: String,
        period: String,
        detail: String,
        accentColor: Int,
        countView: TextView?,
        action: () -> Unit
    ) = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(7), dp(8), dp(7))
        background = NexusDesignSystem.Materials.button(context)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }

        val line = View(context).apply { setBackgroundColor(accentColor) }
        addView(line, LayoutParams(-1, dp(4)).apply { bottomMargin = dp(5) })
        addView(TextView(context).apply {
            text = title
            textSize = 13f
            setTextColor(ink)
            typeface = bold
            maxLines = 1
            includeFontPadding = false
        })
        addView(TextView(context).apply {
            text = period
            textSize = 10.5f
            setTextColor(muted)
            setPadding(0, dp(2), 0, 0)
        })
        val detailView = countView ?: TextView(context)
        detailView.apply {
            text = detail
            textSize = 11f
            setTextColor(muted)
            maxLines = 1
            setPadding(0, dp(2), 0, 0)
        }
        addView(detailView)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
