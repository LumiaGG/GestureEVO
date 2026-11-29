package io.github.lumiagg.gestureevo.utils

import android.graphics.Color
import android.graphics.drawable.GradientDrawable

internal class RadialOverlayBackground : GradientDrawable() {
    init {
        gradientType = RADIAL_GRADIENT
        gradientRadius = 1f
    }

    fun setTintColor(color: Int) {
        colors = intArrayOf(color, Color.TRANSPARENT)
    }

    fun position(width: Int, height: Int, centerX: Float, centerY: Float) {
        if (width <= 0 || height <= 0) return
        gradientRadius = maxOf(width, height).toFloat()
        setGradientCenter(centerX / width, centerY / height)
    }
}
