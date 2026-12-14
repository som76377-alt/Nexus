package com.nexus.music.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.Build
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.graphics.drawable.GradientDrawable
import kotlin.math.PI
import kotlin.math.sin
import com.nexus.music.R
import com.nexus.music.playback.PlaybackSnapshot

/** Full-screen Now Playing presentation. All transport commands are delegated to PlaybackConnection. */
class NowPlayingView(
    context: Context,
    private val onClose: () -> Unit,
    private val onToggle: () -> Unit,
    private val onSeek: (Long) -> Unit
) : LinearLayout(context) {
    private val vinylDiscResource = R.drawable.vinyl_disc
    private val tonearmResource = R.drawable.tonearm

    private val ink = NexusDesignSystem.Palette.foreground
    private val paper = NexusDesignSystem.Palette.canvas
    private val muted = NexusDesignSystem.Palette.muted
    private val green = NexusDesignSystem.Palette.muted
    private val copper = NexusDesignSystem.Palette.muted
    private val experienceSettings = NexusExperienceSettings(context)
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var tiltRegistered = false
    private val tiltListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!isShown || experienceSettings.effectsShouldBeReduced()) {
                unregisterTilt()
                return
            }
            val limit = dp(6).toFloat()
            disc.translationX = -(event.values[0] * dp(1).toFloat() * 0.35f).coerceIn(-limit, limit)
            disc.translationY = -(event.values[1] * dp(1).toFloat() * 0.25f).coerceIn(-limit, limit)
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    private val disc = ImageView(context)
    private val tonearm = ImageView(context)
    private val title = TextView(context)
    private val artist = TextView(context)
    private val elapsed = TextView(context)
    private val remaining = TextView(context)
    private val seek = SeekBar(context)
    private val play = ImageButton(context)
    private var durationMs = 0L
    private var isSeeking = false
    private var lastPositionMs = 0L
    private var lastSnapshotPlaying: Boolean? = null
    private var lastSnapshot: PlaybackSnapshot? = null
    private var discAnimator: ValueAnimator? = null
    private var speedAnimator: ValueAnimator? = null
    private var armAnimator: ValueAnimator? = null
    private var currentSpeed = 0f
    private var armAngle = REST_ANGLE
    private var armLift = 0f
    private var discAngle = 0f
    private var deckState = VinylMotion.DeckState.STOPPED
    private var armPhase = VinylMotion.ArmPhase.RESTING
    private val liftDistancePx = dp(LIFT_HEIGHT_DP)

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(16), dp(24), dp(24))
        background = MaterialSurface.background(context, MaterialSurface.Role.CANVAS)

        val top = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val close = button("⌄", 28f, ink).apply {
            background = NexusDesignSystem.Materials.control(context, 24)
            contentDescription = "Close Now Playing"
            setOnClickListener { onClose() }
        }
        top.addView(close, LayoutParams(dp(52), dp(48)))
        val label = text("Now playing", 14f, muted, false)
        top.addView(label, LayoutParams(0, -2, 1f))
        addView(top, LayoutParams(-1, dp(52)))

        val stage = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }
        disc.apply {
            setImageResource(vinylDiscResource)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        stage.addView(disc, FrameLayout.LayoutParams(dp(DISC_SIZE_DP), dp(DISC_SIZE_DP), Gravity.CENTER))
        tonearm.apply {
            setImageResource(tonearmResource)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            pivotX = dp(TONEARM_PIVOT_X_DP).toFloat()
            pivotY = dp(TONEARM_PIVOT_Y_DP).toFloat()
            translationX = dp(TONEARM_TRANSLATION_X_DP).toFloat()
            translationY = dp(TONEARM_TRANSLATION_Y_DP).toFloat()
            rotation = REST_ANGLE
        }
        stage.addView(tonearm, FrameLayout.LayoutParams(dp(TONEARM_WIDTH_DP), dp(TONEARM_HEIGHT_DP), Gravity.CENTER))
        addView(stage, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })

        title.apply {
            textSize = 27f
            setTextColor(ink)
            typeface = NexusDesignSystem.Type.display(context)
            gravity = Gravity.CENTER
            maxLines = 2
        }
        addView(title, LayoutParams(-1, -2).apply { topMargin = dp(8) })
        artist.apply {
            textSize = 14f
            setTextColor(muted)
            gravity = Gravity.CENTER
        }
        addView(artist, LayoutParams(-1, -2).apply { topMargin = dp(5) })

        val timeline = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        elapsed.apply { textSize = 11f; setTextColor(muted); typeface = Typeface.MONOSPACE }
        remaining.apply { textSize = 11f; setTextColor(muted); typeface = Typeface.MONOSPACE; gravity = Gravity.END }
        timeline.addView(elapsed, LayoutParams(dp(48), -2))
        seek.max = 1000
        seek.progressTintList = android.content.res.ColorStateList.valueOf(NexusDesignSystem.Palette.metal)
        seek.thumbTintList = android.content.res.ColorStateList.valueOf(NexusDesignSystem.Palette.metal)
        seek.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(82, 45, 127, 160))
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) { if (fromUser) isSeeking = true }
            override fun onStartTrackingTouch(bar: SeekBar?) { isSeeking = true }
            override fun onStopTrackingTouch(bar: SeekBar?) {
                if (durationMs > 0L) onSeek(durationMs * (bar?.progress ?: 0) / 1000L)
                isSeeking = false
            }
        })
        timeline.addView(seek, LayoutParams(0, dp(48), 1f))
        timeline.addView(remaining, LayoutParams(dp(48), -2))
        addView(timeline, LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })

        val controls = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
        }
        val back = button("−15", 14f, ink).apply {
            background = NexusDesignSystem.Materials.button(context, primary = false, radiusDp = 32)
            contentDescription = "Seek backward 15 seconds"
        }
        controls.addView(back, LayoutParams(dp(64), dp(64)))
        play.apply {
            background = NexusDesignSystem.Materials.button(
                context, primary = true, radiusDp = 38, oval = true
            )
            setImageDrawable(TransportGlyph(context, false))
            contentDescription = "Play"
            setOnClickListener { onToggle() }
        }
        controls.addView(play, LayoutParams(dp(76), dp(76)).apply {
            marginStart = dp(18); marginEnd = dp(18)
        })
        val forward = button("+15", 14f, ink).apply {
            background = NexusDesignSystem.Materials.button(context, primary = false, radiusDp = 32)
            contentDescription = "Seek forward 15 seconds"
        }
        controls.addView(forward, LayoutParams(dp(64), dp(64)))
        addView(controls, LayoutParams(-1, dp(88)).apply { topMargin = dp(10) })
        back.setOnClickListener {
            if (durationMs > 0L) onSeek((lastPositionMs - 15_000L).coerceAtLeast(0L))
        }
        forward.setOnClickListener {
            if (durationMs > 0L) onSeek((lastPositionMs + 15_000L).coerceAtMost(durationMs))
        }
    }

    fun render(snapshot: PlaybackSnapshot) {
        lastSnapshot = snapshot
        title.text = snapshot.title.ifBlank { "Nothing playing" }
        artist.text = snapshot.artist.ifBlank { "No track selected" }
        durationMs = snapshot.durationMs
        lastPositionMs = snapshot.positionMs
        elapsed.text = clock(snapshot.positionMs)
        remaining.text = if (durationMs > 0L) "−${clock((durationMs - snapshot.positionMs).coerceAtLeast(0L))}" else "—:—"
        if (!isSeeking) seek.progress = if (durationMs > 0L) ((snapshot.positionMs * 1000L) / durationMs).toInt().coerceIn(0, 1000) else 0
        seek.isEnabled = durationMs > 0L
        play.setImageDrawable(TransportGlyph(context, snapshot.playWhenReady))
        play.contentDescription = if (snapshot.playWhenReady) "Pause" else "Play"

        val playing = snapshot.title.isNotBlank() && snapshot.playWhenReady
        when {
            lastSnapshotPlaying == null -> {
                lastSnapshotPlaying = playing
                if (playing) beginPlay(snapshot.positionMs, snapshot.durationMs)
            }
            playing && lastSnapshotPlaying != true -> {
                lastSnapshotPlaying = true
                beginPlay(snapshot.positionMs, snapshot.durationMs)
            }
            !playing && lastSnapshotPlaying == true -> {
                lastSnapshotPlaying = false
                beginPause()
            }
            playing -> trackArm(snapshot.positionMs, snapshot.durationMs)
        }
    }

    /** Album artwork is intentionally not shown on the record in this player design. */
    @Suppress("UNUSED_PARAMETER")
    fun setArtwork(url: String?) = Unit

    private fun beginPlay(positionMs: Long, duration: Long) {
        if (!animationsEnabled()) {
            stopAllMotion()
            currentSpeed = 1f
            deckState = VinylMotion.DeckState.PLAYING
            armAngle = VinylMotion.trackingAngle(positionMs, duration, PLAY_START_ANGLE, PLAY_END_ANGLE)
            armLift = 0f
            armPhase = VinylMotion.ArmPhase.TRACKING
            disc.rotation = discAngle
            applyArmFrame()
            refreshLayers()
            return
        }
        animateSpeedTo(1f)
        cancelArmAnimation()
        armPhase = VinylMotion.ArmPhase.LIFTING
        animateArmValue(armLift, 1f, ARM_LIFT_MS) {
            val target = VinylMotion.trackingAngle(positionMs, duration, PLAY_START_ANGLE, PLAY_END_ANGLE)
            armPhase = VinylMotion.ArmPhase.SWINGING_TO_GROOVE
            animateArmAngle(target, ARM_SWING_MS) {
                armPhase = VinylMotion.ArmPhase.LOWERING
                lateinit var settle: ValueAnimator
                settle = ValueAnimator.ofFloat(0f, 1f).apply {
                    this.duration = ARM_SETTLE_MS
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener { animator ->
                        val fraction = animator.animatedValue as Float
                        armAngle = VinylMotion.blend(target - ARM_OVERSHOOT_DEGREES, target, fraction) +
                            sin(PI * fraction).toFloat() * ARM_OVERSHOOT_DEGREES
                        armLift = 1f - fraction
                        applyArmFrame()
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (armAnimator !== settle) return
                            armAngle = target
                            armLift = 0f
                            applyArmFrame()
                            armPhase = VinylMotion.ArmPhase.TRACKING
                            refreshLayers()
                        }
                    })
                }
                armAnimator = settle
                settle.start()
            }
        }
    }

    private fun beginPause() {
        if (!animationsEnabled()) {
            stopAllMotion()
            currentSpeed = 0f
            deckState = VinylMotion.DeckState.STOPPED
            armAngle = REST_ANGLE
            armLift = 0f
            armPhase = VinylMotion.ArmPhase.RESTING
            disc.rotation = discAngle
            applyArmFrame()
            stopFrameTicker()
            refreshLayers()
            return
        }
        animateSpeedTo(0f)
        cancelArmAnimation()
        armPhase = VinylMotion.ArmPhase.LIFTING
        animateArmValue(armLift, 1f, ARM_LIFT_MS) {
            armPhase = VinylMotion.ArmPhase.SWINGING_TO_REST
            animateArmAngle(REST_ANGLE, ARM_SWING_MS) {
                armPhase = VinylMotion.ArmPhase.LOWERING
                animateArmValue(armLift, 0f, ARM_SETTLE_MS) {
                    armPhase = VinylMotion.ArmPhase.RESTING
                    refreshLayers()
                }
            }
        }
    }

    private fun trackArm(positionMs: Long, duration: Long) {
        if (armLift > 0.01f || armPhase == VinylMotion.ArmPhase.SWINGING_TO_GROOVE ||
            armPhase == VinylMotion.ArmPhase.LOWERING || armPhase == VinylMotion.ArmPhase.LIFTING
        ) return
        val target = VinylMotion.trackingAngle(positionMs, duration, PLAY_START_ANGLE, PLAY_END_ANGLE)
        if (kotlin.math.abs(target - armAngle) < TRACKING_EPSILON_DEGREES) return
        if (!animationsEnabled()) {
            cancelArmAnimation()
            armAngle = target
            applyArmFrame()
            return
        }
        armPhase = VinylMotion.ArmPhase.TRACKING
        animateArmAngle(target, SEEK_GLIDE_MS) { armPhase = VinylMotion.ArmPhase.TRACKING }
    }

    private fun animateSpeedTo(target: Float) {
        val previousAnimator = speedAnimator
        speedAnimator = null
        previousAnimator?.cancel()
        val start = currentSpeed
        if (kotlin.math.abs(target - start) < 0.001f) {
            currentSpeed = target
            deckState = if (target > 0f) VinylMotion.DeckState.PLAYING else VinylMotion.DeckState.STOPPED
            if (target > 0f) startFrameTicker() else stopFrameTicker()
            refreshLayers()
            return
        }
        val accelerating = target > start
        deckState = VinylMotion.deckStateFor(target > 0f, currentSpeed)
        if (target > 0f) startFrameTicker()
        val duration = if (accelerating) SPIN_UP_MS else SPIN_DOWN_MS
        lateinit var animator: ValueAnimator
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = LinearInterpolator()
            addUpdateListener { animation ->
                currentSpeed = VinylMotion.blend(start, target, VinylMotion.speedRamp(animation.animatedValue as Float, accelerating))
                deckState = when {
                    target > 0f && currentSpeed >= 0.999f -> VinylMotion.DeckState.PLAYING
                    target > 0f -> VinylMotion.DeckState.SPINNING_UP
                    currentSpeed > 0.001f -> VinylMotion.DeckState.SPINNING_DOWN
                    else -> VinylMotion.DeckState.STOPPED
                }
                if (currentSpeed <= 0.001f && target == 0f) {
                    currentSpeed = 0f
                    deckState = VinylMotion.DeckState.STOPPED
                    stopFrameTicker()
                }
                refreshLayers()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (speedAnimator !== animator) return
                    currentSpeed = target
                    deckState = if (target > 0f) VinylMotion.DeckState.PLAYING else VinylMotion.DeckState.STOPPED
                    if (target == 0f) stopFrameTicker()
                    refreshLayers()
                }
            })
        }
        speedAnimator = animator
        animator.start()
    }

    private fun animateArmValue(from: Float, to: Float, durationMs: Long, end: () -> Unit) {
        lateinit var animator: ValueAnimator
        animator = ValueAnimator.ofFloat(from, to).apply {
            duration = durationMs
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                armLift = it.animatedValue as Float
                applyArmFrame()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (armAnimator !== animator) return
                    armLift = to
                    applyArmFrame()
                    end()
                }
            })
        }
        armAnimator = animator
        animator.start()
    }

    private fun animateArmAngle(target: Float, durationMs: Long, end: () -> Unit) {
        val previousAnimator = armAnimator
        armAnimator = null
        previousAnimator?.cancel()
        val from = armAngle
        lateinit var animator: ValueAnimator
        animator = ValueAnimator.ofFloat(from, target).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator(1.35f)
            addUpdateListener {
                armAngle = it.animatedValue as Float
                applyArmFrame()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (armAnimator !== animator) return
                    armAngle = target
                    applyArmFrame()
                    end()
                }
            })
        }
        armAnimator = animator
        animator.start()
    }

    private fun applyArmFrame() {
        tonearm.rotation = armAngle
        tonearm.translationY = dp(TONEARM_TRANSLATION_Y_DP) - liftDistancePx * armLift
        tonearm.elevation = dp(1) + dp(ARM_SHADOW_HEIGHT_DP) * armLift
    }

    /** One short spin is triggered by the play-state change; there is no infinite frame loop. */
    private fun startFrameTicker() {
        if (discAnimator?.isRunning == true) return
        lateinit var spin: ValueAnimator
        spin = ValueAnimator.ofFloat(discAngle, discAngle + 360f).apply {
            duration = 2_400L
            interpolator = LinearInterpolator()
            addUpdateListener { animator ->
                discAngle = ((animator.animatedValue as Float) % 360f)
                disc.rotation = discAngle
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (discAnimator !== spin) return
                    discAngle = 0f
                    disc.rotation = 0f
                    discAnimator = null
                    refreshLayers()
                }
            })
        }
        discAnimator = spin
        disc.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        spin.start()
    }

    private fun stopFrameTicker() {
        discAnimator?.cancel()
        discAnimator = null
        disc.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    private fun cancelArmAnimation() {
        val previousAnimator = armAnimator
        armAnimator = null
        previousAnimator?.cancel()
    }

    private fun stopAllMotion() {
        discAnimator?.cancel()
        discAnimator = null
        val previousSpeedAnimator = speedAnimator
        speedAnimator = null
        previousSpeedAnimator?.cancel()
        val previousArmAnimator = armAnimator
        armAnimator = null
        previousArmAnimator?.cancel()
        disc.setLayerType(View.LAYER_TYPE_NONE, null)
        tonearm.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    private fun refreshLayers() {
        val animating = discAnimator?.isRunning == true || speedAnimator?.isRunning == true || armAnimator?.isRunning == true
        val layer = if (animating) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
        disc.setLayerType(layer, null)
        tonearm.setLayerType(layer, null)
    }

    private fun animationsEnabled(): Boolean =
        !experienceSettings.effectsShouldBeReduced() &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled())

    private fun registerTilt() {
        if (tiltRegistered || !isShown || experienceSettings.effectsShouldBeReduced()) return
        val sensor = accelerometer ?: return
        tiltRegistered = sensorManager.registerListener(tiltListener, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    private fun unregisterTilt() {
        if (tiltRegistered) sensorManager.unregisterListener(tiltListener)
        tiltRegistered = false
        disc.translationX = 0f
        disc.translationY = 0f
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView !== this) return
        if (visibility != VISIBLE) {
            unregisterTilt()
            stopAllMotion()
        } else {
            registerTilt()
            resumeMotionIfNeeded()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        registerTilt()
        resumeMotionIfNeeded()
    }

    override fun onDetachedFromWindow() {
        unregisterTilt()
        stopAllMotion()
        super.onDetachedFromWindow()
    }

    private fun resumeMotionIfNeeded() {
        val snapshot = lastSnapshot ?: return
        if (!isShown || visibility != VISIBLE) return
        val playing = snapshot.title.isNotBlank() && snapshot.playWhenReady
        if (playing) {
            currentSpeed = currentSpeed.coerceIn(0f, 1f)
            beginPlay(snapshot.positionMs, snapshot.durationMs)
        } else {
            currentSpeed = 0f
            armAngle = REST_ANGLE
            armLift = 0f
            deckState = VinylMotion.DeckState.STOPPED
            armPhase = VinylMotion.ArmPhase.RESTING
            applyArmFrame()
        }
    }

    private fun button(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        isClickable = true; isFocusable = true
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean) = TextView(context).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun clock(ms: Long): String {
        val seconds = (ms.coerceAtLeast(0L) / 1000L)
        return String.format("%d:%02d", seconds / 60L, seconds % 60L)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private class TransportGlyph(context: Context, private val playing: Boolean) : android.graphics.drawable.Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = NexusDesignSystem.Palette.metalForeground }
        override fun draw(canvas: Canvas) {
            val b = bounds; val s = minOf(b.width(), b.height()) * .38f
            val l = b.centerX() - s / 2f; val t = b.centerY() - s / 2f
            if (playing) {
                canvas.drawRect(l, t, l + s * .3f, t + s, paint)
                canvas.drawRect(l + s * .65f, t, l + s, t + s, paint)
            } else {
                val path = Path().apply { moveTo(l, t); lineTo(l + s, b.centerY().toFloat()); lineTo(l, t + s); close() }
                canvas.drawPath(path, paint)
            }
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Android graphics API") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    private companion object {
        const val DISC_SIZE_DP = 286
        const val TONEARM_WIDTH_DP = 152
        const val TONEARM_HEIGHT_DP = 191
        const val TONEARM_PIVOT_X_DP = 115
        const val TONEARM_PIVOT_Y_DP = 41
        const val TONEARM_TRANSLATION_X_DP = 101
        const val TONEARM_TRANSLATION_Y_DP = -69
        const val REST_ANGLE = -44f
        const val PLAY_START_ANGLE = -27f
        const val PLAY_END_ANGLE = -13f
        const val LIFT_HEIGHT_DP = 4
        const val ARM_SHADOW_HEIGHT_DP = 6
        const val ARM_LIFT_MS = 220L
        const val ARM_SWING_MS = 800L
        const val ARM_SETTLE_MS = 320L
        const val ARM_OVERSHOOT_DEGREES = 2.5f
        const val SPIN_UP_MS = 1_200L
        const val SPIN_DOWN_MS = 1_800L
        const val SEEK_GLIDE_MS = 300L
        const val TRACKING_EPSILON_DEGREES = 0.08f
    }
}
