package com.nexus.music.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable

/**
 * Shared visual language for Nexus.
 *
 * This reversible experiment uses the optimistic, translucent blue-glass language of early
 * desktop media software. Materials are native Android drawables: no generated artwork,
 * bitmap noise, continuously animated sheen, or additional rendering dependency.
 */
object NexusDesignSystem {
    object Palette {
        val canvas = Color.rgb(218, 243, 250)
        val surface = Color.rgb(246, 253, 255)
        val raised = Color.rgb(205, 237, 248)
        val foreground = Color.rgb(9, 49, 78)
        val muted = Color.rgb(57, 105, 131)
        val metal = Color.rgb(0, 132, 195)
        val metalForeground = Color.WHITE

        val aqua = Color.rgb(53, 198, 216)
        val sky = Color.rgb(92, 183, 226)
        val deepBlue = Color.rgb(0, 91, 153)
        val glassEdge = Color.argb(225, 255, 255, 255)

        // Compatibility aliases retained for older screens and genre components.
        val archiveIvory get() = canvas
        val carbonInk get() = foreground
        val deepVinylGreen get() = metal
        val sleeveWhite get() = surface
        val oxblood = Color.rgb(173, 75, 99)
        val cobalt = Color.rgb(42, 120, 190)
        val terracotta = Color.rgb(216, 119, 73)
        val ochre = Color.rgb(222, 172, 65)
        val jade = Color.rgb(44, 153, 133)
        val dustyRose = Color.rgb(204, 117, 145)
        val plum = Color.rgb(128, 101, 167)
        val petrol = Color.rgb(31, 135, 151)
        val saffron = Color.rgb(224, 178, 62)

        // Compatibility with the original semantic token API used across older UI components.
        val nightBackground: Int get() = canvas
        val nightSurface: Int get() = surface
        val nightElevated: Int get() = raised
        val nightText: Int get() = foreground
        val nightMuted: Int get() = muted
        val nightGreen: Int get() = metal
        val nightCopper: Int get() = metal
        val nightPlum: Int get() = muted
        val nightGold: Int get() = metal
        val background: Int get() = canvas
        val accent: Int get() = metal
        val accentForeground: Int get() = metalForeground
    }

    /**
     * Native glass treatments: vertical colour gradients, a fine white rim and one static
     * reflection layer. The effect stays restrained so text and album art remain clear.
     */
    object Materials {
        @Suppress("UNUSED_PARAMETER")
        fun canvas(context: Context): Drawable =
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.rgb(241, 252, 255),
                    Color.rgb(220, 244, 251),
                    Color.rgb(194, 231, 244)
                )
            )

        fun panel(context: Context, radiusDp: Int): Drawable = layered(
            context,
            intArrayOf(Color.WHITE, Color.rgb(239, 250, 253), Color.rgb(211, 239, 248)),
            radiusDp,
            oval = false
        )

        fun control(context: Context, radiusDp: Int): Drawable = layered(
            context,
            intArrayOf(Color.WHITE, Color.rgb(231, 249, 253), Color.rgb(181, 229, 243)),
            radiusDp,
            oval = false
        )

        fun button(context: Context, primary: Boolean, radiusDp: Int, oval: Boolean = false): Drawable =
            layered(
                context,
                if (primary) {
                    intArrayOf(Color.rgb(222, 249, 255), Color.rgb(103, 201, 235), Color.rgb(12, 128, 190))
                } else {
                    intArrayOf(Color.WHITE, Color.rgb(229, 248, 253), Color.rgb(160, 220, 239))
                },
                radiusDp,
                oval
            )

        fun solid(context: Context, color: Int, radiusDp: Int): Drawable =
            GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(context, radiusDp).toFloat()
                setStroke(dp(context, 1), Color.argb(105, 255, 255, 255))
            }

        private fun layered(context: Context, colors: IntArray, radiusDp: Int, oval: Boolean): Drawable {
            fun shape(stops: IntArray): GradientDrawable =
                GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, stops).apply {
                    shape = if (oval) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
                    cornerRadius = dp(context, radiusDp).toFloat()
                    setStroke(dp(context, 1), Color.argb(235, 255, 255, 255))
                }

            val base = shape(colors)
            val reflection = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(206, 255, 255, 255), Color.argb(74, 255, 255, 255), Color.TRANSPARENT)
            ).apply {
                shape = if (oval) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
                cornerRadius = dp(context, radiusDp).toFloat()
                setStroke(0, Color.TRANSPARENT)
            }
            return LayerDrawable(arrayOf(base, reflection)).apply {
                val inset = dp(context, 1)
                setLayerInset(1, inset, inset, inset, dp(context, (radiusDp / 2).coerceAtLeast(2)))
            }
        }

        private fun dp(context: Context, value: Int): Int =
            (value * context.resources.displayMetrics.density).toInt()
    }

    object Type {
        // Platform faces approximate the Segoe-style hierarchy without proprietary font files.
        @Suppress("UNUSED_PARAMETER")
        fun interfaceText(context: Context): Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        @Suppress("UNUSED_PARAMETER")
        fun display(context: Context): Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        @Suppress("UNUSED_PARAMETER")
        fun experimental(context: Context): Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        @Suppress("UNUSED_PARAMETER")
        fun editorial(context: Context): Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        @Suppress("UNUSED_PARAMETER")
        fun technical(context: Context): Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
    }

    object Spacing {
        const val screenHorizontal = 22
        const val screenVertical = 24
        const val sectionGap = 28
        const val compactGap = 8
        const val controlHeight = 48
        const val navigationHeight = 56
        const val miniPlayerArtwork = 48
        const val minimumTouchTarget = 48
    }

    object Shape {
        const val media = 8
        const val control = 12
        const val large = 22
        const val artworkCorner = media
        const val controlCorner = control
        const val panelCorner = large
    }
}
