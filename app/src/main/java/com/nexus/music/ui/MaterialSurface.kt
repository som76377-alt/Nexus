package com.nexus.music.ui

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.FrameLayout

/** Shared presentation surface backed by the reversible Aero material tokens. */
class MaterialSurface(
    context: Context,
    role: Role
) : FrameLayout(context) {
    enum class Role { CANVAS, LARGE_SURFACE, CONTROL, RECESSED }

    init {
        background = background(context, role)
        elevation = when (role) { Role.CANVAS -> 0f; Role.LARGE_SURFACE -> dp(4).toFloat(); Role.CONTROL -> dp(2).toFloat(); Role.RECESSED -> 0f }
        clipToOutline = role != Role.CANVAS
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        fun background(context: Context, role: Role): Drawable = when (role) {
            Role.CANVAS -> NexusDesignSystem.Materials.canvas(context)
            Role.LARGE_SURFACE -> NexusDesignSystem.Materials.panel(context, NexusDesignSystem.Shape.large)
            Role.CONTROL -> NexusDesignSystem.Materials.control(context, NexusDesignSystem.Shape.control)
            Role.RECESSED -> NexusDesignSystem.Materials.recessed(context, NexusDesignSystem.Shape.control)
        }
    }
}
