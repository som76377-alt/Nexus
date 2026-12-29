package com.nexus.music.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Private reader branch Profile: a deliberately empty launch surface for the shared PDF reader.
 * Account, room and playback features remain owned by their existing screens.
 */
class YouView(
    context: Context,
    private val onPickPdf: () -> Unit
) : LinearLayout(context) {

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(NexusDesignSystem.Palette.canvas)
        setPadding(dp(24), dp(24), dp(24), dp(24))
        minimumHeight = dp(420)

        val upload = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(34), dp(30), dp(34), dp(30))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(NexusDesignSystem.Palette.surface)
                setStroke(dp(1), NexusDesignSystem.Palette.muted)
            }
            isClickable = true
            isFocusable = true
            contentDescription = "Choose a PDF from your device"
            setOnClickListener { onPickPdf() }
        }

        upload.addView(TextView(context).apply {
            text = "+"
            textSize = 42f
            gravity = Gravity.CENTER
            setTextColor(NexusDesignSystem.Palette.foreground)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }, LayoutParams(dp(72), dp(72)))

        upload.addView(TextView(context).apply {
            text = "Upload a book"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(NexusDesignSystem.Palette.foreground)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, dp(10), 0, 0)
        }, LayoutParams(-2, -2))

        upload.addView(TextView(context).apply {
            text = "Choose a PDF from your device"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(NexusDesignSystem.Palette.muted)
            setPadding(0, dp(6), 0, 0)
        }, LayoutParams(-2, -2))

        addView(upload, LayoutParams(-2, -2))
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
