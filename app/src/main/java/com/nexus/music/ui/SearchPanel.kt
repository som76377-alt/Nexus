package com.nexus.music.ui

import android.graphics.Color
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import com.nexus.music.R
import com.nexus.music.catalog.YoutubeSearchScope

/**
 * Search controls and result slots. Query execution, scope and paging remain Activity-owned.
 */
class SearchPanel(
    context: android.content.Context,
    initialScope: YoutubeSearchScope,
    private val onSearchRequested: () -> Unit,
    private val onScopeSelected: (YoutubeSearchScope) -> Unit
) : LinearLayout(context) {
    val queryInput: EditText
    val statusText = NexusUi.text(
        context, "", 12f, NexusUi.Colors.muted
    ).apply {
        visibility = GONE
        minHeight = NexusUi.dp(context, 40)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(NexusUi.dp(context, 5), NexusUi.dp(context, 5), 0, NexusUi.dp(context, 5))
        isFocusable = true
        setOnClickListener { onSearchRequested() }
    }

    val resultsContainer = LinearLayout(context).apply {
        orientation = VERTICAL
    }

    init {
        orientation = VERTICAL
        background = NexusDesignSystem.Materials.panel(context)
        setPadding(NexusUi.dp(context, 8), NexusUi.dp(context, 8), NexusUi.dp(context, 8), NexusUi.dp(context, 8))

        val searchRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = NexusDesignSystem.Materials.recessed(context, NexusDesignSystem.Palette.document)
            setPadding(NexusUi.dp(context, 7), 0, NexusUi.dp(context, 5), 0)
        }

        queryInput = EditText(context).apply {
            hint = "Songs, artists, albums..."
            setHintTextColor(NexusUi.Colors.muted)
            setTextColor(NexusUi.Colors.foreground)
            textSize = 15f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            minHeight = NexusUi.dp(context, 44)
            setPadding(NexusUi.dp(context, 6), 0, NexusUi.dp(context, 4), 0)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    onSearchRequested()
                    true
                } else false
            }
        }
        searchRow.addView(queryInput, LayoutParams(0, NexusUi.dp(context, 46), 1f))

        val searchButton = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            minimumWidth = NexusUi.dp(context, 82)
            minimumHeight = NexusUi.dp(context, 42)
            setPadding(NexusUi.dp(context, 7), 0, NexusUi.dp(context, 7), 0)
            background = NexusDesignSystem.Materials.button(context, primary = true)
            isClickable = true
            isFocusable = true
            contentDescription = "Search"
            setOnClickListener { onSearchRequested() }
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_nexus_search)
                imageTintList = android.content.res.ColorStateList.valueOf(NexusUi.Colors.foreground)
            }, LayoutParams(NexusUi.dp(context, 18), NexusUi.dp(context, 18)))
            addView(NexusUi.text(context, "Search", 12f, NexusUi.Colors.foreground, true).apply {
                setPadding(NexusUi.dp(context, 4), 0, 0, 0)
            })
        }
        searchRow.addView(searchButton, LayoutParams(-2, NexusUi.dp(context, 42)))
        addView(searchRow, LayoutParams(-1, -2).apply {
            bottomMargin = NexusUi.dp(context, 5)
        })
        addView(statusText, LayoutParams(-1, -2))
        addView(resultsContainer, LayoutParams(-1, -2))
    }

    fun setSelectedScope(scope: YoutubeSearchScope) {
        // Nexus search uses the global All scope.
    }
}
