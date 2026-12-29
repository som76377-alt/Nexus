package com.nexus.music.diagnostics

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.nexus.music.recommendations.ListeningSignalDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ListeningEventsDiagnosticsActivity : Activity() {
    private val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var eventsText: TextView
    private lateinit var copyButton: Button
    private var formattedEvents = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(Color.rgb(14, 16, 20))
        }
        root.addView(TextView(this).apply {
            text = "Listening events"
            textSize = 20f
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Most recent 50 recorded listening events."
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(0, 12, 0, 16)
        })
        copyButton = Button(this).apply {
            text = "Copy listening events"
            isEnabled = false
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText("Nexus listening events", formattedEvents)
                )
                Toast.makeText(
                    this@ListeningEventsDiagnosticsActivity,
                    "Listening events copied",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        root.addView(copyButton)
        eventsText = TextView(this).apply {
            text = "Loading listening events…"
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.rgb(220, 224, 232))
            setPadding(0, 18, 0, 0)
            setTextIsSelectable(true)
        }
        root.addView(
            ScrollView(this).apply { addView(eventsText) },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        setContentView(root)
        loadEvents()
    }

    private fun loadEvents() {
        screenScope.launch {
            val events = withContext(Dispatchers.IO) {
                ListeningSignalDatabase.get(applicationContext)
                    .listeningEvents()
                    .recentEvents(50)
            }
            val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            formattedEvents = events.joinToString("\n\n") { event ->
                buildString {
                    append("Time: ").append(formatter.format(Date(event.occurredAtMs)))
                    append("\nTitle: ").append(event.title)
                    append("\nSeconds heard: ").append(event.listenedMs / 1_000L)
                    append("\nSkipped: ").append(event.isNegative)
                    append("\nPositive: ").append(event.isPositive)
                    append("\nReplay number: ").append(event.replayIndex)
                }
            }
            eventsText.text = formattedEvents.ifBlank {
                "No listening events have been recorded yet."
            }
            copyButton.isEnabled = formattedEvents.isNotBlank()
        }
    }

    override fun onDestroy() {
        screenScope.cancel()
        super.onDestroy()
    }
}
