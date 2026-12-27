package com.ella.ai

/**
 * Bounds of the stylized water surface level accepted from agent commands and local saves.
 * Water is an environment feature of the Studio scene, not a pickable scene object.
 */
object WaterSurface {
    const val DEFAULT_LEVEL = -0.35f
    const val MIN_LEVEL = -5f
    const val MAX_LEVEL = 5f
    const val DEFAULT_SEA = 1f / 3f
    const val MAX_TSUNAMI = 12f

    fun sanitizeLevel(value: Float): Float =
        if (value.isFinite()) value.coerceIn(MIN_LEVEL, MAX_LEVEL) else DEFAULT_LEVEL

    fun sanitizeSea(value: Float): Float =
        if (value.isFinite()) value.coerceIn(0f, 1f) else DEFAULT_SEA

    fun sanitizeTsunami(value: Float): Float =
        if (value.isFinite()) value.coerceIn(0f, MAX_TSUNAMI) else 0f
}
