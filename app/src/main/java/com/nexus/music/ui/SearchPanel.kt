package com.nexus.music.ui

import android.graphics.Color
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.graphics.drawable.GradientDrawable
import com.nexus.music.catalog.YoutubeSearchScope

/**
 * Home search controls and their presentation containers.
 *
 * Search execution and result rendering remain owned by MainActivity; this view only reports
 * search and scope intents and exposes the status/results slots for the Activity to populate.
 */
class SearchPanel(
    context: android.content.Context,
    initialScope: YoutubeSearchScope,
    private val onSearchRequested: () -> Unit,
    private val onScopeSelected: (YoutubeSearchScope) -> Unit
) : LinearLayout(context) {
    val queryInput: EditText
    val statusText = NexusUi.text(
        context,
        "",
        13f,
        NexusUi.Colors.muted
    ).apply {
        visibility = GONE
        minHeight = NexusUi.dp(context, 48)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, NexusUi.dp(context, 8), 0, NexusUi.dp(context, 8))
        isFocusable = true
        setOnClickListener { onSearchRequested() }
    }

    val resultsContainer = LinearLayout(context).apply {
        orientation = VERTICAL
        background = NexusDesignSystem.Materials.recessed(context, 16)
        setPadding(NexusUi.dp(context, 5), NexusUi.dp(context, 6), NexusUi.dp(context, 5), NexusUi.dp(context, 6))
        elevation = NexusUi.dp(context, 1).toFloat()
    }


    init {
        orientation = VERTICAL
        background = NexusDesignSystem.Materials.panel(context, 28)
        setPadding(NexusUi.dp(context, 13), NexusUi.dp(context, 13), NexusUi.dp(context, 13), NexusUi.dp(context, 12))

        val searchRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = NexusDesignSystem.Materials.control(context, 16)
            setPadding(NexusUi.dp(context, 14), 0, NexusUi.dp(context, 6), 0)
        }

        queryInput = EditText(context).apply {
            hint = "Songs, artists, albums..."
            setHintTextColor(NexusUi.Colors.muted)
            setTextColor(NexusUi.Colors.foreground)
            textSize = 15f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, NexusUi.dp(context, 15), 0, NexusUi.dp(context, 15))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    onSearchRequested()
                    true
                } else {
                    false
                }
            }
        }

        searchRow.addView(queryInput, LayoutParams(0, NexusUi.dp(context, 54), 1f))
        val searchButton = NexusUi.text(context, "Search", 13f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            minWidth = NexusUi.dp(context, 72)
            minHeight = NexusUi.dp(context, 44)
            isClickable = true
            isFocusable = true
            background = NexusDesignSystem.Materials.button(context, primary = true, radiusDp = 24)
            elevation = NexusUi.dp(context, 2).toFloat()
            setPadding(NexusUi.dp(context, 12), 0, NexusUi.dp(context, 12), 0)
            setOnClickListener { onSearchRequested() }
        }
        searchRow.addView(searchButton, LayoutParams(-2, NexusUi.dp(context, 44)))
        addView(searchRow, LayoutParams(-1, -2).apply {
            bottomMargin = NexusUi.dp(context, 8)
        })
        addView(statusText, LayoutParams(-1, -2))
        addView(resultsContainer, LayoutParams(-1, -2))
    }

    fun setSelectedScope(scope: YoutubeSearchScope) {
        // Search remains in the global All scope.
    }
}
