package com.nexus.music.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable

/**
 * Shared 2007–2011 Aero / Aqua visual language.
 *
 * All finishes are static native Android drawing primitives. No AI-generated artwork,
 * runtime blur loops, per-frame bitmap generation, or extra rendering dependency is used.
 * Android View hierarchies do not expose CSS backdrop-filter, so the translucent glass is
 * simulated with layered glass gradients and double bevels rather than claiming true blur.
 */
object NexusDesignSystem {
    object Palette {
        val canvas = Color.rgb(172, 224, 245)
        val surface = Color.rgb(232, 249, 255)
        val raised = Color.rgb(187, 230, 247)
        val foreground = Color.rgb(4, 42, 72)
        val muted = Color.rgb(38, 91, 121)
        val metal = Color.rgb(0, 119, 184)
        val metalForeground = Color.WHITE
        val aqua = Color.rgb(58, 202, 226)
        val sky = Color.rgb(83, 180, 231)
        val deepBlue = Color.rgb(0, 74, 132)
        val glassEdge = Color.argb(238, 255, 255, 255)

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

    object Materials {
        fun canvas(context: Context): Drawable = AeroWallpaperDrawable()

        fun panel(context: Context, radiusDp: Int): Drawable = glass(context, radiusDp, false)

        fun control(context: Context, radiusDp: Int): Drawable = glass(context, radiusDp, true)

        fun recessed(context: Context, radiusDp: Int): Drawable {
            val radius = dp(context, radiusDp).toFloat()
            val base = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb(238, 8, 66, 102),
                    Color.argb(225, 23, 111, 150),
                    Color.argb(232, 10, 76, 116)
                )
            ).apply {
                cornerRadius = radius
                setStroke(dp(context, 1), Color.argb(230, 0, 37, 67))
            }
            val insetRim = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = (radius - dp(context, 1)).coerceAtLeast(0).toFloat()
                setStroke(dp(context, 1), Color.argb(155, 255, 255, 255))
            }
            val topShadow = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(118, 0, 19, 43), Color.argb(32, 0, 32, 54), Color.TRANSPARENT)
            ).apply { cornerRadius = radius }
            val bottomEdge = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.argb(238, 255, 255, 255), Color.argb(80, 210, 246, 255), Color.TRANSPARENT)
            ).apply { cornerRadius = radius }
            return LayerDrawable(arrayOf(base, topShadow, insetRim, bottomEdge)).apply {
                setLayerInset(1, dp(context, 2), dp(context, 2), dp(context, 2), dp(context, 3))
                setLayerInset(2, dp(context, 1), dp(context, 1), dp(context, 1), dp(context, 1))
                setLayerInset(3, dp(context, 2), dp(context, 2), dp(context, 2), dp(context, 1))
            }
        }

        fun button(context: Context, primary: Boolean, radiusDp: Int, oval: Boolean = false): Drawable =
            GlossyButtonDrawable(context, primary, radiusDp, oval)

        fun solid(context: Context, color: Int, radiusDp: Int): Drawable =
            GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(context, radiusDp).toFloat()
                setStroke(dp(context, 1), Color.argb(225, 255, 255, 255))
            }

        private fun glass(context: Context, radiusDp: Int, compact: Boolean): Drawable {
            val radius = dp(context, radiusDp).toFloat()
            val base = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (compact) {
                    intArrayOf(
                        Color.argb(246, 255, 255, 255),
                        Color.argb(220, 224, 249, 255),
                        Color.argb(228, 145, 213, 239)
                    )
                } else {
                    intArrayOf(
                        Color.argb(239, 255, 255, 255),
                        Color.argb(218, 235, 250, 255),
                        Color.argb(228, 174, 226, 245)
                    )
                }
            ).apply {
                cornerRadius = radius
                setStroke(dp(context, 1), Color.argb(225, 0, 48, 83))
            }
            val inner = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = (radius - dp(context, 1)).coerceAtLeast(0).toFloat()
                setStroke(dp(context, 1), Color.argb(248, 255, 255, 255))
            }
            val gloss = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb(220, 255, 255, 255),
                    Color.argb(112, 255, 255, 255),
                    Color.argb(18, 255, 255, 255),
                    Color.TRANSPARENT
                )
            ).apply {
                cornerRadius = radius
            }
            val bottomRim = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.argb(205, 255, 255, 255), Color.TRANSPARENT)
            ).apply { cornerRadius = radius }
            return LayerDrawable(arrayOf(base, gloss, inner, bottomRim)).apply {
                val inset = dp(context, 1)
                setLayerInset(1, inset, inset, inset, dp(context, (radiusDp * 0.54f).toInt().coerceAtLeast(2)))
                setLayerInset(2, inset, inset, inset, inset)
                setLayerInset(3, dp(context, 2), dp(context, 2), dp(context, 2), inset)
            }
        }

        private fun dp(context: Context, value: Int): Int =
            (value * context.resources.displayMetrics.density).toInt()
    }

    object Type {
        // Tahoma is requested first; Android resolves the system face on devices without it.
        @Suppress("UNUSED_PARAMETER")
        fun interfaceText(context: Context): Typeface = Typeface.create("tahoma", Typeface.NORMAL)
        @Suppress("UNUSED_PARAMETER")
        fun display(context: Context): Typeface = Typeface.create("tahoma", Typeface.BOLD)
        @Suppress("UNUSED_PARAMETER")
        fun experimental(context: Context): Typeface = Typeface.create("tahoma", Typeface.BOLD)
        @Suppress("UNUSED_PARAMETER")
        fun editorial(context: Context): Typeface = Typeface.create("tahoma", Typeface.NORMAL)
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

    private class GlossyButtonDrawable(
        private val context: Context,
        private val primary: Boolean,
        private val radiusDp: Int,
        private val oval: Boolean
    ) : Drawable() {
        private val density = context.resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density
            color = Color.argb(245, 0, 42, 82)
        }
        private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density
            color = Color.argb(250, 255, 255, 255)
        }
        private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var alphaValue = 255

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            rect.set(b.left + density * 0.7f, b.top + density * 0.7f, b.right - density * 0.7f, b.bottom - density * 0.7f)
            val radius = if (oval) rect.height() / 2f else radiusDp * density
            val colors = if (primary) {
                intArrayOf(
                    Color.rgb(255, 255, 255),
                    Color.rgb(242, 253, 255),
                    Color.rgb(0, 111, 191),
                    Color.rgb(0, 185, 236)
                )
            } else {
                intArrayOf(
                    Color.rgb(255, 255, 255),
                    Color.rgb(247, 254, 255),
                    Color.rgb(151, 216, 239),
                    Color.rgb(91, 183, 221)
                )
            }
            fill.shader = LinearGradient(
                0f, rect.top, 0f, rect.bottom,
                colors,
                floatArrayOf(0f, 0.49f, 0.50f, 1f),
                Shader.TileMode.CLAMP
            )
            val save = canvas.save()
            if (oval) canvas.drawOval(rect, fill) else canvas.drawRoundRect(rect, radius, radius, fill)
            fill.shader = null
            outer.alpha = alphaValue
            inner.alpha = alphaValue
            if (oval) {
                canvas.drawOval(rect, outer)
                val innerRect = RectF(rect).apply { inset(density, density) }
                canvas.drawOval(innerRect, inner)
            } else {
                canvas.drawRoundRect(rect, radius, radius, outer)
                val innerRect = RectF(rect).apply { inset(density, density) }
                canvas.drawRoundRect(innerRect, (radius - density).coerceAtLeast(0f), (radius - density).coerceAtLeast(0f), inner)
            }

            // The sharp specular band is a deliberate 49/50% highlight split, not a moving sheen.
            shine.shader = LinearGradient(
                0f, rect.top, 0f, rect.top + rect.height() * 0.5f,
                intArrayOf(Color.argb(220, 255, 255, 255), Color.argb(82, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 0.49f, 1f),
                Shader.TileMode.CLAMP
            )
            if (oval) canvas.drawOval(rect, shine) else canvas.drawRoundRect(rect, radius, radius, shine)
            shine.shader = null
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) { alphaValue = alpha.coerceIn(0, 255); invalidateSelf() }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            fill.colorFilter = colorFilter
            shine.colorFilter = colorFilter
            invalidateSelf()
        }
        @Deprecated("Deprecated in Android graphics API")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        override fun getIntrinsicWidth(): Int = -1
        override fun getIntrinsicHeight(): Int = -1
    }

    /** Static scenic vector wallpaper: blue atmosphere, water bands and a green horizon. */
    private class AeroWallpaperDrawable : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rect = RectF()
        private var alphaValue = 255

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            val save = canvas.save()
            canvas.translate(b.left.toFloat(), b.top.toFloat())

            paint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Color.rgb(78, 177, 229), Color.rgb(174, 231, 249), Color.rgb(225, 249, 255)),
                floatArrayOf(0f, 0.54f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = RadialGradient(
                w * 0.78f, h * 0.16f, h * 0.38f,
                intArrayOf(Color.argb(205, 255, 255, 239), Color.argb(70, 255, 255, 255), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(w * 0.78f, h * 0.16f, h * 0.38f, paint)

            // Soft high-altitude cloud banks.
            paint.shader = null
            paint.color = Color.argb(118, 255, 255, 255)
            canvas.drawOval(w * 0.08f, h * 0.19f, w * 0.48f, h * 0.27f, paint)
            canvas.drawOval(w * 0.16f, h * 0.16f, w * 0.56f, h * 0.24f, paint)
            canvas.drawOval(w * 0.59f, h * 0.32f, w * 0.94f, h * 0.39f, paint)

            // A distant green horizon gives the translucent panels actual colour depth.
            path.reset()
            path.moveTo(0f, h * 0.71f)
            path.cubicTo(w * 0.22f, h * 0.65f, w * 0.39f, h * 0.72f, w * 0.58f, h * 0.68f)
            path.cubicTo(w * 0.75f, h * 0.64f, w * 0.89f, h * 0.7f, w, h * 0.65f)
            path.lineTo(w, h)
            path.lineTo(0f, h)
            path.close()
            paint.shader = LinearGradient(0f, h * 0.66f, 0f, h, Color.rgb(93, 181, 112), Color.rgb(13, 112, 83), Shader.TileMode.CLAMP)
            canvas.drawPath(path, paint)

            // Layered aqua water / aurora ribbon above the green bank.
            path.reset()
            path.moveTo(0f, h * 0.80f)
            path.cubicTo(w * 0.18f, h * 0.74f, w * 0.35f, h * 0.78f, w * 0.52f, h * 0.75f)
            path.cubicTo(w * 0.72f, h * 0.72f, w * 0.86f, h * 0.79f, w, h * 0.73f)
            path.lineTo(w, h * 0.86f)
            path.cubicTo(w * 0.78f, h * 0.9f, w * 0.38f, h * 0.84f, 0f, h * 0.91f)
            path.close()
            paint.shader = LinearGradient(0f, h * 0.72f, 0f, h * 0.91f,
                intArrayOf(Color.argb(185, 98, 213, 227), Color.argb(120, 27, 145, 181), Color.argb(80, 255, 255, 255)),
                null, Shader.TileMode.CLAMP)
            canvas.drawPath(path, paint)

            // A few restrained water droplets, drawn as glass rings rather than bitmap effects.
            val drops = arrayOf(
                floatArrayOf(0.11f, 0.48f, 0.014f),
                floatArrayOf(0.84f, 0.53f, 0.019f),
                floatArrayOf(0.72f, 0.44f, 0.010f),
                floatArrayOf(0.31f, 0.57f, 0.009f)
            )
            drops.forEach { d ->
                val cx = w * d[0]
                val cy = h * d[1]
                val r = h * d[2]
                paint.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.35f, r * 1.9f,
                    intArrayOf(Color.argb(110, 255, 255, 255), Color.argb(38, 164, 233, 255), Color.argb(5, 0, 85, 138)),
                    null, Shader.TileMode.CLAMP)
                canvas.drawCircle(cx, cy, r, paint)
                paint.shader = null
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = (h * 0.0016f).coerceAtLeast(1f)
                paint.color = Color.argb(130, 255, 255, 255)
                canvas.drawCircle(cx, cy, r, paint)
                paint.style = Paint.Style.FILL
            }

            paint.shader = null
            paint.color = Color.argb(105, 255, 255, 255)
            paint.strokeWidth = (h * 0.0018f).coerceAtLeast(1f)
            paint.style = Paint.Style.STROKE
            canvas.drawArc(w * 0.65f, h * 0.1f, w * 0.98f, h * 0.52f, 205f, 62f, false, paint)
            paint.style = Paint.Style.FILL
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) { alphaValue = alpha.coerceIn(0, 255); invalidateSelf() }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
        @Deprecated("Deprecated in Android graphics API")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
