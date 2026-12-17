package com.nexus.music.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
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
 * Compact document-like Home workspace.
 * Navigation, section dividers and controls follow the supplied classic web-editor reference.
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
    private val dailyDetail = TextView(context)
    private val weeklyDetail = TextView(context)
    private var dailyControl: View? = null
    private var weeklyControl: View? = null

    init {
        orientation = VERTICAL
        setPadding(dp(3), dp(3), dp(3), dp(20))

        addSectionHeading("Library")
        val shortcuts = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        shortcuts.addView(commandButton("History", "Recent listens", R.drawable.ic_nexus_history, onHistory),
            LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        shortcuts.addView(commandButton("Playlists", "Your collections", R.drawable.ic_nexus_playlist, onPlaylists),
            LayoutParams(0, dp(48), 1f))
        addView(shortcuts, LayoutParams(-1, -2))

        addSectionHeading("Genres and activities")
        val presetGrid = LinearLayout(context).apply { orientation = VERTICAL }
        categories.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            pair.forEachIndexed { index, category ->
                row.addView(
                    presetButton(category),
                    LayoutParams(0, dp(46), 1f).apply {
                        if (index == 0) marginEnd = dp(6)
                    }
                )
            }
            if (pair.size == 1) row.addView(View(context), LayoutParams(0, dp(46), 1f))
            presetGrid.addView(row, LayoutParams(-1, dp(46)).apply {
                bottomMargin = dp(5)
            })
        }
        addView(presetGrid, LayoutParams(-1, -2))

        addSectionHeading("Listening mixes")
        val mixScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(1), dp(5), dp(3))
        }
        val mixRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        dailyControl = mixButton(
            title = "Daily Mood",
            detail = mixCount("day", dailyCount),
            accent = Color.rgb(151, 66, 83),
            detailView = dailyDetail,
            action = onDailyMix
        )
        mixRow.addView(dailyControl, LayoutParams(dp(154), dp(66)).apply { marginEnd = dp(6) })
        weeklyControl = mixButton(
            title = "Weekly Mood",
            detail = mixCount("week", weeklyCount),
            accent = Color.rgb(42, 102, 133),
            detailView = weeklyDetail,
            action = onWeeklyMix
        )
        mixRow.addView(weeklyControl, LayoutParams(dp(154), dp(66)).apply { marginEnd = dp(6) })
        mixRow.addView(
            mixButton(
                title = "Blend",
                detail = "Tracks heard together",
                accent = Color.rgb(105, 71, 137),
                detailView = null,
                action = onBlend
            ),
            LayoutParams(dp(154), dp(66))
        )
        mixScroll.addView(mixRow)
        addView(mixScroll, LayoutParams(-1, dp(71)))

        updateMixCounts(dailyCount, weeklyCount)
    }

    fun updateMixCounts(dailyCount: Int, weeklyCount: Int) {
        dailyDetail.text = mixCount("day", dailyCount)
        weeklyDetail.text = mixCount("week", weeklyCount)
        dailyControl?.visibility = if (dailyCount > 0) View.VISIBLE else View.GONE
        weeklyControl?.visibility = if (weeklyCount > 0) View.VISIBLE else View.GONE
    }

    private fun mixCount(period: String, count: Int): String =
        if (count <= 0) "Waiting for your $period listens"
        else "$count tracks · last $period"

    private fun addSectionHeading(title: String) {
        addView(TextView(context).apply {
            text = title
            textSize = 14f
            setTextColor(ink)
            typeface = bold
            includeFontPadding = false
            setPadding(dp(2), dp(11), 0, dp(4))
        }, LayoutParams(-1, -2))
        val rule = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(View(context).apply {
                setBackgroundColor(NexusDesignSystem.Palette.edgeMid)
            }, LayoutParams(-1, dp(1)))
            addView(View(context).apply {
                setBackgroundColor(NexusDesignSystem.Palette.edgeLight)
            }, LayoutParams(-1, dp(1)))
        }
        addView(rule, LayoutParams(-1, dp(2)).apply {
            bottomMargin = dp(6)
        })
    }

    private fun commandButton(
        title: String,
        detail: String,
        iconResource: Int,
        action: () -> Unit
    ) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(3), dp(6), dp(3))
        background = NexusDesignSystem.Materials.button(context)
        isClickable = true
        isFocusable = true
        contentDescription = title
        setOnClickListener { action() }

        addView(ImageView(context).apply {
            setImageResource(iconResource)
            imageTintList = android.content.res.ColorStateList.valueOf(ink)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LayoutParams(dp(22), dp(22)))
        val labels = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, 0, 0)
        }
        labels.addView(TextView(context).apply {
            text = title
            textSize = 13f
            setTextColor(ink)
            typeface = bold
            includeFontPadding = false
        })
        labels.addView(TextView(context).apply {
            text = detail
            textSize = 10f
            setTextColor(muted)
            maxLines = 1
        })
        addView(labels, LayoutParams(0, -2, 1f))
    }

    private fun presetButton(category: HomeDiscoveryCategory) =
        LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
            background = NexusDesignSystem.Materials.button(context)
            isClickable = true
            isFocusable = true
            contentDescription = "Play ${category.label} mix"
            setOnClickListener { onCategorySelected(category) }

            addView(View(context).apply {
                setBackgroundColor(category.startColor)
            }, LayoutParams(dp(4), -1).apply { marginEnd = dp(6) })
            addView(TextView(context).apply {
                text = category.label
                textSize = 12.5f
                setTextColor(ink)
                typeface = bold
                maxLines = 1
                includeFontPadding = false
            }, LayoutParams(0, -2, 1f))
            addView(TextView(context).apply {
                text = "›"
                textSize = 17f
                setTextColor(muted)
                gravity = Gravity.CENTER
            }, LayoutParams(dp(14), -1))
        }

    private fun mixButton(
        title: String,
        detail: String,
        accent: Int,
        detailView: TextView?,
        action: () -> Unit
    ) = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(7), dp(6), dp(7), dp(6))
        background = NexusDesignSystem.Materials.button(context)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
        addView(View(context).apply {
            setBackgroundColor(accent)
        }, LayoutParams(-1, dp(3)).apply { bottomMargin = dp(5) })
        addView(TextView(context).apply {
            text = title
            textSize = 12.5f
            setTextColor(ink)
            typeface = bold
            maxLines = 1
            includeFontPadding = false
        })
        val sub = detailView ?: TextView(context)
        sub.apply {
            text = detail
            textSize = 10f
            setTextColor(muted)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }
        addView(sub)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
