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
    enum class Role { CANVAS, LARGE_SURFACE, CONTROL }

    init {
        background = background(context, role)
        clipToOutline = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    companion object {
        fun background(context: Context, role: Role): Drawable = when (role) {
            Role.CANVAS -> NexusDesignSystem.Materials.canvas(context)
            Role.LARGE_SURFACE -> NexusDesignSystem.Materials.panel(context, NexusDesignSystem.Shape.large)
            Role.CONTROL -> NexusDesignSystem.Materials.control(context, NexusDesignSystem.Shape.control)
        }
    }
}
