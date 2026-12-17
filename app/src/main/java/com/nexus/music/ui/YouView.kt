package com.nexus.music.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.nexus.music.R

/** Account, connection, effects and version settings in the shared classic panel language. */
class YouView(
    context: Context,
    partnerStatus: String,
    roomStatus: String,
    reduceEffects: Boolean,
    hapticsEnabled: Boolean,
    private val onReduceEffectsChanged: (Boolean) -> Unit,
    private val onHapticsChanged: (Boolean) -> Unit,
    private val onAbout: () -> Unit
) : LinearLayout(context) {
    private val ink = NexusDesignSystem.Palette.foreground
    private val muted = NexusDesignSystem.Palette.muted

    init {
        orientation = VERTICAL
        background = NexusDesignSystem.Materials.document(context)
        setPadding(dp(8), dp(8), dp(8), dp(18))

        addView(sectionPanel("Account and connection") {
            addView(statusRow("Partner", partnerStatus))
            addView(statusRow("Room", roomStatus))
        }, LayoutParams(-1, -2).apply { bottomMargin = dp(7) })

        addView(sectionPanel("Appearance and response") {
            addView(settingRow("Reduce effects", "Use fewer visual effects", reduceEffects, onReduceEffectsChanged))
            addView(settingRow("Haptics", "Vibration on selected actions", hapticsEnabled, onHapticsChanged))
        }, LayoutParams(-1, -2).apply { bottomMargin = dp(7) })

        val version = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Unavailable"
        addView(sectionPanel("Application") {
            addView(statusRow("Version", version))
            val about = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                isClickable = true
                isFocusable = true
                background = NexusDesignSystem.Materials.button(context)
                setPadding(dp(8), 0, dp(8), 0)
                setOnClickListener { onAbout() }
            }
            about.addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_nexus_settings)
                imageTintList = android.content.res.ColorStateList.valueOf(ink)
            }, LayoutParams(dp(22), dp(22)))
            about.addView(TextView(context).apply {
                text = "About Nexus"
                textSize = 13f
                setTextColor(ink)
                typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
                setPadding(dp(8), 0, 0, 0)
            })
            addView(about, LayoutParams(-1, dp(48)).apply { topMargin = dp(5) })
        })
    }

    private fun sectionPanel(title: String, build: LinearLayout.() -> Unit) =
        LinearLayout(context).apply {
            orientation = VERTICAL
            background = NexusDesignSystem.Materials.panel(context)
            setPadding(dp(8), dp(7), dp(8), dp(8))
            addView(TextView(context).apply {
                text = title
                textSize = 14f
                setTextColor(ink)
                typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
                setPadding(dp(2), 0, 0, dp(6))
            }, LayoutParams(-1, -2))
            build()
        }

    private fun statusRow(label: String, value: String) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(40)
        setPadding(dp(7), 0, dp(7), 0)
        addView(TextView(context).apply {
            text = label
            textSize = 12.5f
            setTextColor(ink)
        }, LayoutParams(0, -2, 1f))
        addView(TextView(context).apply {
            text = value
            textSize = 12f
            setTextColor(muted)
            gravity = Gravity.END
        })
    }

    private fun settingRow(
        title: String,
        summary: String,
        enabled: Boolean,
        onChanged: (Boolean) -> Unit
    ) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setMinimumHeight(dp(54))
        setPadding(dp(7), dp(3), dp(7), dp(3))
        val labels = LinearLayout(context).apply { orientation = VERTICAL }
        labels.addView(TextView(context).apply {
            text = title
            textSize = 12.5f
            setTextColor(ink)
            typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(context), Typeface.BOLD)
        })
        labels.addView(TextView(context).apply {
            text = summary
            textSize = 11f
            setTextColor(muted)
            setPadding(0, dp(2), 0, 0)
        })
        addView(labels, LayoutParams(0, -2, 1f))
        addView(Switch(context).apply {
            isChecked = enabled
            contentDescription = title
            thumbTintList = android.content.res.ColorStateList.valueOf(ink)
            trackTintList = android.content.res.ColorStateList.valueOf(NexusDesignSystem.Palette.edgeMid)
            setOnCheckedChangeListener { _, checked -> onChanged(checked) }
        }, LayoutParams(-2, -2))
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
