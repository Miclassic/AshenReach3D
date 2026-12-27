package com.ella.ai

import kotlin.math.min
import kotlin.math.sin

/**
 * Tide cycle of the water planet: calm -> receding water -> travelling crest -> flood.
 * Drives the same water uniforms the editor sliders use, so the element is a gameplay
 * timer instead of a decoration. Period is short for phone testing; the design target
 * for the game is 30-40 minutes per cycle.
 */
object TideCycle {
    const val PERIOD = 180f
    const val CREST_HEIGHT = 9f

    data class Snapshot(
        val sea: Float,
        val level: Float,
        val tsunami: Float,
        val center: Float,
        val phase: String,
        val secondsToCrest: Float
    )

    fun at(elapsed: Float, baseSea: Float, baseLevel: Float): Snapshot {
        val p = (elapsed % PERIOD) / PERIOD
        return when {
            p < 0.5f -> Snapshot(baseSea, baseLevel, 0f, -160f, "Штиль", (0.72f - p) * PERIOD)
            p < 0.72f -> {
                val u = (p - 0.5f) / 0.22f
                Snapshot(min(1f, baseSea + 0.25f * u), baseLevel - 0.5f * u, CREST_HEIGHT * u,
                    -160f + 115f * u, "Вода отступает", (0.72f - p) * PERIOD)
            }
            p < 0.86f -> {
                val u = (p - 0.72f) / 0.14f
                Snapshot(min(1f, baseSea + 0.5f), baseLevel - 0.5f, CREST_HEIGHT,
                    -45f + 105f * u, "Гребень!", (0.86f - p) * PERIOD)
            }
            else -> {
                val u = (p - 0.86f) / 0.14f
                Snapshot(baseSea + 0.5f * (1f - u), baseLevel + 0.8f * sin(Math.PI.toFloat() * u),
                    CREST_HEIGHT * (1f - u), 60f + 100f * u, "Наводнение", (1.72f - p) * PERIOD)
            }
        }
    }
}
