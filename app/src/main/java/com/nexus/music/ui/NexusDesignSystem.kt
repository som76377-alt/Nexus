package com.nexus.music.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable

/**
 * Classic desktop-authoring visual system adapted for a portrait phone.
 * Surfaces are deliberately square and use crisp native bevels rather than rounded cards.
 */
object NexusDesignSystem {
    object Palette {
        val canvas = Color.rgb(198, 198, 198)       // Application chrome
        val surface = Color.rgb(224, 224, 224)      // Neutral panel face
        val raised = Color.rgb(212, 212, 212)       // Raised control face
        val pressed = Color.rgb(184, 184, 184)
        val foreground = Color.rgb(24, 24, 24)
        val muted = Color.rgb(72, 72, 72)
        val metal = Color.rgb(49, 91, 148)          // Classic selection blue
        val metalForeground = Color.WHITE
        val document = Color.rgb(255, 252, 203)     // Warm editing workspace
        val panel = Color.rgb(205, 205, 205)
        val edgeDark = Color.rgb(48, 48, 48)
        val edgeMid = Color.rgb(112, 112, 112)
        val edgeLight = Color.WHITE
        val focus = Color.rgb(49, 91, 148)

        // Compatibility names retained for existing screens and tests.
        val archiveIvory: Int get() = document
        val carbonInk: Int get() = foreground
        val deepVinylGreen: Int get() = metal
        val sleeveWhite: Int get() = surface
        val oxblood: Int get() = muted
        val cobalt: Int get() = metal
        val terracotta: Int get() = muted
        val ochre: Int get() = muted
        val jade: Int get() = muted
        val dustyRose: Int get() = muted
        val plum: Int get() = muted
        val petrol: Int get() = muted
        val saffron: Int get() = metal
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

    object Type {
        // Use a reliable platform sans face; do not ship an imitation of a proprietary font.
        fun interfaceText(context: Context): Typeface =
            Typeface.create("sans-serif", Typeface.NORMAL)
        fun display(context: Context): Typeface =
            Typeface.create("sans-serif", Typeface.BOLD)
        fun experimental(context: Context): Typeface = display(context)
        fun editorial(context: Context): Typeface = interfaceText(context)
        fun technical(context: Context): Typeface =
            Typeface.create("monospace", Typeface.NORMAL)
    }

    object Spacing {
        const val screenHorizontal = 12
        const val screenVertical = 10
        const val sectionGap = 14
        const val compactGap = 6
        const val controlHeight = 44
        const val navigationHeight = 48
        const val miniPlayerArtwork = 42
        const val minimumTouchTarget = 44
    }

    object TypeScale {
        const val micro = 10f
        const val caption = 11f
        const val supporting = 12f
        const val body = 14f
        const val section = 15f
        const val screenTitle = 18f
        const val pageTitle = 20f
    }

    object Shape {
        const val control = 0
        const val media = 0
        const val large = 0
        const val artworkCorner = 0
        const val controlCorner = 0
        const val panelCorner = 0
    }

    object Materials {
        fun raised(context: Context, fill: Int = Palette.raised): Drawable =
            ClassicBevelDrawable(context, fill, sunken = false)

        fun recessed(context: Context, fill: Int = Palette.surface): Drawable =
            ClassicBevelDrawable(context, fill, sunken = true)

        fun document(context: Context): Drawable =
            ClassicBevelDrawable(context, Palette.document, sunken = true)

        fun panel(context: Context, fill: Int = Palette.surface): Drawable =
            ClassicBevelDrawable(context, fill, sunken = false)

        fun button(context: Context, primary: Boolean = false): StateListDrawable {
            val states = StateListDrawable()
            states.addState(
                intArrayOf(-android.R.attr.state_enabled),
                ClassicBevelDrawable(context, Palette.panel, sunken = true, disabled = true)
            )
            states.addState(
                intArrayOf(android.R.attr.state_pressed),
                ClassicBevelDrawable(context, Palette.pressed, sunken = true)
            )
            states.addState(
                intArrayOf(android.R.attr.state_focused),
                ClassicBevelDrawable(context, if (primary) Palette.document else Palette.surface, sunken = false, focused = true)
            )
            states.addState(
                intArrayOf(),
                ClassicBevelDrawable(context, if (primary) Color.rgb(218, 226, 238) else Palette.raised, sunken = false)
            )
            return states
        }
    }
}

/** Crisp two-edge bevel, drawn at display density without bitmap assets or blurry shadows. */
private class ClassicBevelDrawable(
    context: Context,
    private val fillColor: Int,
    private val sunken: Boolean,
    private val disabled: Boolean = false,
    private val focused: Boolean = false
) : Drawable() {
    private val density = context.resources.displayMetrics.density
    private val fillPaint = Paint().apply { color = fillColor; style = Paint.Style.FILL }
    private val edgePaint = Paint().apply { style = Paint.Style.STROKE; strokeWidth = density.coerceAtLeast(1f) }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val outer = RectF(
            b.left + density * 0.5f,
            b.top + density * 0.5f,
            b.right - density * 0.5f,
            b.bottom - density * 0.5f
        )
        canvas.drawRect(outer, fillPaint)

        val topLeft = when {
            focused -> NexusDesignSystem.Palette.focus
            disabled -> NexusDesignSystem.Palette.edgeMid
            sunken -> NexusDesignSystem.Palette.edgeDark
            else -> NexusDesignSystem.Palette.edgeLight
        }
        val bottomRight = when {
            disabled -> NexusDesignSystem.Palette.edgeMid
            sunken -> NexusDesignSystem.Palette.edgeLight
            else -> NexusDesignSystem.Palette.edgeDark
        }
        val mid = NexusDesignSystem.Palette.edgeMid

        // Raised: white top/left, dark bottom/right. Recessed: the inverse.
        edgePaint.color = topLeft
        canvas.drawLine(outer.left, outer.top, outer.right, outer.top, edgePaint)
        canvas.drawLine(outer.left, outer.top, outer.left, outer.bottom, edgePaint)
        edgePaint.color = bottomRight
        canvas.drawLine(outer.left, outer.bottom, outer.right, outer.bottom, edgePaint)
        canvas.drawLine(outer.right, outer.top, outer.right, outer.bottom, edgePaint)

        val inset = density * 1.5f
        if (outer.width() > inset * 2f && outer.height() > inset * 2f) {
            val inner = RectF(outer).apply { inset(inset, inset) }
            edgePaint.color = if (sunken) NexusDesignSystem.Palette.edgeLight else mid
            canvas.drawLine(inner.left, inner.top, inner.right, inner.top, edgePaint)
            canvas.drawLine(inner.left, inner.top, inner.left, inner.bottom, edgePaint)
            edgePaint.color = if (sunken) mid else NexusDesignSystem.Palette.edgeLight
            canvas.drawLine(inner.left, inner.bottom, inner.right, inner.bottom, edgePaint)
            canvas.drawLine(inner.right, inner.top, inner.right, inner.bottom, edgePaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        edgePaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        edgePaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Android graphics API")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}