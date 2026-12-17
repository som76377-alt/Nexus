package com.nexus.music.ui

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.FrameLayout

/** Root canvas and shared classic bevel surfaces for the app. */
class MaterialSurface(
    context: Context,
    role: Role
) : FrameLayout(context) {
    enum class Role { CANVAS, LARGE_SURFACE, CONTROL }

    init {
        setBackgroundColor(
            when (role) {
                Role.CANVAS -> NexusDesignSystem.Palette.canvas
                Role.LARGE_SURFACE -> NexusDesignSystem.Palette.surface
                Role.CONTROL -> NexusDesignSystem.Palette.raised
            }
        )
        clipToOutline = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    companion object {
        fun background(context: Context, role: Role): Drawable =
            when (role) {
                Role.CANVAS -> NexusDesignSystem.Materials.document(context)
                Role.LARGE_SURFACE -> NexusDesignSystem.Materials.panel(context)
                Role.CONTROL -> NexusDesignSystem.Materials.raised(context)
            }
    }
}
