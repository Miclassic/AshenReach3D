package com.ella.ai

/**
 * Bounds of the stylized water surface level accepted from agent commands and local saves.
 * Water is an environment feature of the Studio scene, not a pickable scene object.
 */
object WaterSurface {
    const val DEFAULT_LEVEL = -0.35f
    const val MIN_LEVEL = -5f
    const val MAX_LEVEL = 5f

    fun sanitizeLevel(value: Float): Float =
        if (value.isFinite()) value.coerceIn(MIN_LEVEL, MAX_LEVEL) else DEFAULT_LEVEL
}
