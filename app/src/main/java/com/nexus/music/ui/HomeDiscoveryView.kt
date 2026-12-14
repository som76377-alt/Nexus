package com.nexus.music.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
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

/** Focused Home: library shortcuts, history-based mixes, and deliberate music presets. */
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
    private val boldTypeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
    private val dailySubtitle = TextView(context)
    private val weeklySubtitle = TextView(context)
    private var dailyCard: View? = null
    private var weeklyCard: View? = null

    init {
        orientation = VERTICAL
        setPadding(0, dp(5), 0, dp(30))

        addView(TextView(context).apply {
            text = "Nexus"
            textSize = 31f
            setTextColor(ink)
            typeface = boldTypeface
            letterSpacing = -0.025f
        }, LayoutParams(-1, -2))

        addView(TextView(context).apply {
            text = "YOUR MUSIC, YOUR WAY"
            textSize = 10f
            letterSpacing = 0.16f
            setTextColor(muted)
            typeface = boldTypeface
            setPadding(0, dp(4), 0, dp(18))
        }, LayoutParams(-1, -2))

        val shortcuts = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        shortcuts.addView(shortcut("History", "Your recent listens", onHistory), LayoutParams(0, dp(62), 1f).apply {
            marginEnd = dp(8)
        })
        shortcuts.addView(shortcut("Playlists", "Your collections", onPlaylists), LayoutParams(0, dp(62), 1f))
        addView(shortcuts, LayoutParams(-1, -2))

        addSectionHeading("YOUR MIXES", "Built from what you have been playing")
        val mixScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, 0, dp(6), 0)
        }
        val mixRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        dailyCard = mixCard(
                title = "Daily Mood Playlist",
                kicker = "LAST 24 HOURS",
                subtitle = countText("day", dailyCount),
                start = Color.rgb(132, 51, 86),
                end = Color.rgb(205, 91, 104),
                subtitleView = dailySubtitle,
                action = onDailyMix
            )
        mixRow.addView(dailyCard, LayoutParams(dp(252), dp(126)).apply { marginEnd = dp(10) })
        weeklyCard = mixCard(
                title = "Weekly Playlist",
                kicker = "LAST 7 DAYS",
                subtitle = countText("week", weeklyCount),
                start = Color.rgb(35, 91, 111),
                end = Color.rgb(63, 151, 148),
                subtitleView = weeklySubtitle,
                action = onWeeklyMix
            )
        mixRow.addView(weeklyCard, LayoutParams(dp(252), dp(126)).apply { marginEnd = dp(10) })
        mixRow.addView(
            mixCard(
                title = "Blend Playlist",
                kicker = "TWO LISTENING TASTES",
                subtitle = "Partner taste sync is not ready yet",
                start = Color.rgb(83, 59, 124),
                end = Color.rgb(137, 89, 165),
                action = onBlend
            ),
            LayoutParams(dp(252), dp(126))
        )
        mixScroll.addView(mixRow)
        addView(mixScroll, LayoutParams(-1, dp(134)))

        addSectionHeading("CHOOSE A SOUND", "Tap a preset to start a related mix")
        categories.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            pair.forEachIndexed { index, category ->
                row.addView(
                    presetCard(category),
                    LayoutParams(0, dp(104), 1f).apply {
                        if (index == 0) marginEnd = dp(9)
                    }
                )
            }
            if (pair.size == 1) {
                row.addView(TextView(context), LayoutParams(0, dp(104), 1f))
            }
            addView(row, LayoutParams(-1, dp(104)).apply {
                bottomMargin = dp(9)
            })
        }

        updateMixCounts(dailyCount, weeklyCount)
    }

    fun updateMixCounts(dailyCount: Int, weeklyCount: Int) {
        dailySubtitle.text = countText("day", dailyCount)
        weeklySubtitle.text = countText("week", weeklyCount)
        dailyCard?.visibility = if (dailyCount > 0) View.VISIBLE else View.GONE
        weeklyCard?.visibility = if (weeklyCount > 0) View.VISIBLE else View.GONE
    }

    private fun countText(period: String, count: Int): String =
        if (count <= 0) "Waiting for your $period listens"
        else "$count tracks from your $period"

    private fun addSectionHeading(title: String, subtitle: String) {
        addView(TextView(context).apply {
            text = title
            textSize = 12f
            letterSpacing = 0.13f
            setTextColor(ink)
            typeface = boldTypeface
            setPadding(0, dp(22), 0, dp(4))
        }, LayoutParams(-1, -2))
        addView(TextView(context).apply {
            text = subtitle
            textSize = 12f
            setTextColor(muted)
            setPadding(0, 0, 0, dp(10))
        }, LayoutParams(-1, -2))
    }

    private fun shortcut(title: String, detail: String, action: () -> Unit) =
        LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(12), dp(8))
            background = roundedSurface()
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
            addView(TextView(context).apply {
                text = title
                textSize = 15f
                setTextColor(ink)
                typeface = boldTypeface
            })
            addView(TextView(context).apply {
                text = detail
                textSize = 11f
                setTextColor(muted)
                setPadding(0, dp(2), 0, 0)
            })
        }

    private fun mixCard(
        title: String,
        kicker: String,
        subtitle: String,
        start: Int,
        end: Int,
        subtitleView: TextView? = null,
        action: () -> Unit
    ) = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(15), dp(12), dp(14), dp(12))
        background = gradient(start, end, 20)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
        addView(TextView(context).apply {
            text = kicker
            textSize = 9f
            letterSpacing = 0.13f
            setTextColor(Color.argb(220, 255, 255, 255))
            typeface = boldTypeface
        })
        addView(TextView(context).apply {
            text = title
            textSize = 17f
            setTextColor(Color.WHITE)
            typeface = boldTypeface
            maxLines = 1
            setPadding(0, dp(7), 0, dp(3))
        })
        val description = subtitleView ?: TextView(context)
        description.apply {
            text = subtitle
            textSize = 11f
            setTextColor(Color.argb(235, 255, 255, 255))
            maxLines = 1
        }
        addView(description)
    }

    private fun presetCard(category: HomeDiscoveryCategory) =
        LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(10), dp(10), dp(10))
            background = gradient(category.startColor, category.endColor, 17)
            isClickable = true
            isFocusable = true
            contentDescription = "Play ${category.label} mix"
            setOnClickListener { onCategorySelected(category) }
            addView(TextView(context).apply {
                text = category.label
                textSize = 16f
                setTextColor(Color.WHITE)
                typeface = boldTypeface
                maxLines = 1
            })
            addView(TextView(context).apply {
                text = category.subtitle
                textSize = 10.5f
                setTextColor(Color.argb(230, 255, 255, 255))
                maxLines = 1
                setPadding(0, dp(4), 0, dp(5))
            })
            addView(TextView(context).apply {
                text = "PLAY MIX  ↗"
                textSize = 9f
                letterSpacing = 0.1f
                setTextColor(Color.argb(240, 255, 255, 255))
                typeface = boldTypeface
            })
        }

    private fun gradient(start: Int, end: Int, radius: Int) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(start, end)
    ).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), Color.argb(32, 255, 255, 255))
    }

    private fun roundedSurface() = GradientDrawable().apply {
        setColor(NexusDesignSystem.Palette.surface)
        cornerRadius = dp(16).toFloat()
        setStroke(dp(1), Color.argb(48, 255, 255, 255))
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
