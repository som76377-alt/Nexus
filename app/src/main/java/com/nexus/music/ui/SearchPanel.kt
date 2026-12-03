package com.nexus.music.ui

import android.graphics.Color
import android.view.Gravity
import android.widget.HorizontalScrollView
import org.json.JSONArray
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Home search controls and their presentation containers.
 *
 * Search execution and result rendering remain owned by MainActivity; this view exposes the
 * all-results search field and the status/results slots for the Activity to populate.
 */
class SearchPanel(
    context: android.content.Context,
    private val onSearchRequested: () -> Unit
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
    }

    private val searchModeIndicator: ImageView

    init {
        orientation = VERTICAL

        val searchRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = NexusUi.rounded(context, NexusUi.Colors.surface, 16)
            setPadding(NexusUi.dp(context, 14), 0, NexusUi.dp(context, 6), 0)
        }

        queryInput = EditText(context).apply {
            hint = "Videos, music, artists, channels..."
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

        searchModeIndicator = ImageView(context).apply {
            setImageResource(android.R.drawable.ic_menu_search)
            setColorFilter(NexusUi.Colors.foreground)
            contentDescription = "Search mode: all YouTube videos"
            isClickable = false
            isFocusable = false
            setPadding(NexusUi.dp(context, 7), NexusUi.dp(context, 7), NexusUi.dp(context, 7), NexusUi.dp(context, 7))
        }

        searchRow.addView(queryInput, LayoutParams(0, NexusUi.dp(context, 54), 1f))
        searchRow.addView(searchModeIndicator, LayoutParams(NexusUi.dp(context, 40), NexusUi.dp(context, 48)))
        addView(searchRow, LayoutParams(-1, -2).apply {
            bottomMargin = NexusUi.dp(context, 8)
        })

        val presetScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
        }
        val presetRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        val presets = runCatching {
            val raw = context.assets.open("search-presets.json").bufferedReader().use { it.readText() }
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val label = item.optString("label").trim()
                    val query = item.optString("query").trim()
                    if (label.isNotEmpty() && query.isNotEmpty()) add(label to query)
                }
            }
        }.getOrDefault(emptyList())
        presets.forEach { (label, query) ->
            val preset = NexusUi.text(context, label, 13f, NexusUi.Colors.foreground).apply {
                gravity = Gravity.CENTER
                minHeight = NexusUi.dp(context, 44)
                isClickable = true
                isFocusable = true
                background = NexusUi.rounded(context, NexusUi.Colors.surface, NexusDesignSystem.Shape.control)
                setPadding(NexusUi.dp(context, 12), 0, NexusUi.dp(context, 12), 0)
                setOnClickListener {
                    queryInput.setText(query)
                    queryInput.setSelection(queryInput.text.length)
                    onSearchRequested()
                }
            }
            presetRow.addView(preset, LayoutParams(-2, NexusUi.dp(context, 44)).apply {
                marginEnd = NexusUi.dp(context, 8)
            })
        }
        presetScroll.addView(presetRow)
        addView(presetScroll, LayoutParams(-1, NexusUi.dp(context, 48)).apply {
            bottomMargin = NexusUi.dp(context, 14)
        })

        addView(statusText, LayoutParams(-1, -2))
        addView(resultsContainer, LayoutParams(-1, -2))
    }

}
