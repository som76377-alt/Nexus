package com.nexus.music.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.nexus.music.catalog.YoutubeSearchScope

data class HomeDiscoveryCategory(
    val id: String,
    val label: String,
    val query: String,
    val scope: YoutubeSearchScope
)

data class HomeDiscoveryGroup(
    val title: String,
    val categories: List<HomeDiscoveryCategory>,
    val id: String = title
)

/**
 * Home's local library shortcuts and open-ended discovery browser.
 * Discovery labels are supplied dynamically by the library analysis layer; this view does no networking.
 */
class HomeDiscoveryView(
    context: Context,
    private val onSaved: () -> Unit,
    private val onHistory: () -> Unit,
    private val onPlaylists: () -> Unit,
    private val onBlend: () -> Unit,
    partnerConnected: Boolean,
    categories: List<HomeDiscoveryGroup>,
    private val onCategorySelected: (HomeDiscoveryCategory) -> Unit
) : LinearLayout(context) {
    private val ink = NexusDesignSystem.Palette.foreground
    private val muted = NexusDesignSystem.Palette.muted
    private val interfaceTypeface = NexusDesignSystem.Type.interfaceText(context)
    private val boldTypeface = Typeface.create(interfaceTypeface, Typeface.BOLD)

    init {
        orientation = VERTICAL
        setPadding(0, dp(10), 0, dp(22))

        val hero = LinearLayout(context).apply {
            orientation = VERTICAL
            background = GradientDrawable().apply {
                setColor(NexusDesignSystem.Palette.surface)
                cornerRadius = dp(NexusDesignSystem.Shape.large).toFloat()
                setStroke(dp(1), Color.argb(55, 184, 192, 194))
            }
            setPadding(dp(16), dp(15), dp(16), dp(16))
        }
        hero.addView(TextView(context).apply {
            text = "N E X U S   /   H O M E"
            textSize = 10f
            letterSpacing = 0.12f
            setTextColor(NexusDesignSystem.Palette.metal)
            typeface = boldTypeface
        })
        hero.addView(TextView(context).apply {
            text = "Find your next sound."
            textSize = 25f
            setTextColor(ink)
            typeface = boldTypeface
            setPadding(0, dp(7), 0, dp(3))
        })
        hero.addView(TextView(context).apply {
            text = "Familiar favourites, emerging patterns, and unexpected discoveries."
            textSize = 12f
            setTextColor(muted)
            typeface = interfaceTypeface
        })
        addView(hero, LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val shortcutsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
        }
        val shortcuts = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf(
            "Saved" to onSaved,
            "History" to onHistory,
            "Playlists" to onPlaylists
        ).forEach { (label, action) ->
            shortcuts.addView(shortcut(label, action), LayoutParams(-2, dp(48)).apply {
                marginEnd = dp(10)
            })
        }
        if (partnerConnected) {
            shortcuts.addView(shortcut("Blend", onBlend), LayoutParams(-2, dp(48)))
        }
        shortcutsScroll.addView(shortcuts)
        addView(shortcutsScroll, LayoutParams(-1, dp(52)))

        addView(TextView(context).apply {
            text = "Patterns from your listening"
            textSize = 18f
            setTextColor(ink)
            typeface = boldTypeface
            setPadding(0, dp(12), 0, dp(5))
        }, LayoutParams(-1, -2))

        categories.filter { it.categories.isNotEmpty() }.forEach { group ->
            addView(TextView(context).apply {
                text = group.title
                textSize = 14f
                setTextColor(muted)
                typeface = boldTypeface
                setPadding(0, dp(7), 0, 0)
            }, LayoutParams(-1, -2))

            val categoryScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                setPadding(0, 0, dp(4), 0)
            }
            val categoryRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            group.categories.forEach { category ->
                categoryRow.addView(TextView(context).apply {
                    text = category.label
                    textSize = 13f
                    setTextColor(ink)
                    typeface = interfaceTypeface
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    setPadding(dp(12), 0, dp(12), 0)
                    isClickable = true
                    isFocusable = true
                    background = RippleDrawable(
                        ColorStateList.valueOf(Color.argb(35, 184, 192, 194)),
                        GradientDrawable().apply {
                            setColor(NexusDesignSystem.Palette.surface)
                            cornerRadius = dp(10).toFloat()
                            setStroke(dp(1), Color.argb(65, 184, 192, 194))
                        },
                        null
                    )
                    setOnClickListener { onCategorySelected(category) }
                }, LayoutParams(-2, dp(48)).apply {
                    marginEnd = dp(3)
                })
            }
            categoryScroll.addView(categoryRow)
            addView(categoryScroll, LayoutParams(-1, dp(50)))
        }
    }

    private fun shortcut(label: String, action: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 14f
        setTextColor(ink)
        typeface = boldTypeface
        gravity = Gravity.CENTER
        minWidth = dp(48)
        minHeight = dp(48)
        isClickable = true
        isFocusable = true
        background = GradientDrawable().apply {
            setColor(NexusDesignSystem.Palette.surface)
            cornerRadius = dp(NexusDesignSystem.Shape.control).toFloat()
        }
        setPadding(dp(14), 0, dp(14), 0)
        setOnClickListener { action() }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
