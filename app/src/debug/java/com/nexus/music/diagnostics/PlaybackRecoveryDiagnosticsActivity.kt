package com.nexus.music.diagnostics

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.nexus.music.playback.PlaybackRecoveryTrace

class PlaybackRecoveryDiagnosticsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val trace = PlaybackRecoveryTrace.formattedSnapshot()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(Color.rgb(14, 16, 20))
        }
        root.addView(TextView(this).apply {
            text = "Playback recovery trace"
            textSize = 20f
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Long-press the mini-player to open this screen. Reproduce the network loss, restore internet, then copy this trace."
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(0, 12, 0, 16)
        })
        val copy = Button(this).apply {
            text = "Copy recovery events"
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Nexus playback recovery trace", trace))
                Toast.makeText(this@PlaybackRecoveryDiagnosticsActivity, "Recovery trace copied", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(copy)
        root.addView(Button(this).apply {
            text = "View listening events"
            setOnClickListener {
                startActivity(
                    Intent(
                        this@PlaybackRecoveryDiagnosticsActivity,
                        ListeningEventsDiagnosticsActivity::class.java
                    )
                )
            }
        })
        val body = TextView(this).apply {
            text = trace.ifBlank { "No recovery events recorded in this app process yet." }
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.rgb(220, 224, 232))
            setPadding(0, 18, 0, 0)
            setTextIsSelectable(true)
        }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }
}
