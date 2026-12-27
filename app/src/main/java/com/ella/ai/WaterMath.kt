package com.ella.ai

import kotlin.math.exp
import kotlin.math.sin

/**
 * CPU mirror of the water vertex shader height field, used by floating body physics.
 * Distance amplitude fade of the two shortest swells is omitted: physics only samples
 * near the player, where the shader fade is ~1.
 */
object WaterMath {
    private val WAVES = arrayOf(
        floatArrayOf(0.958f, 0.287f, 0.070f, 1.80f, 4.712f),
        floatArrayOf(0.573f, 0.819f, 0.050f, 1.00f, 6.283f),
        floatArrayOf(-0.371f, 0.928f, 0.030f, 0.55f, 7.854f),
        floatArrayOf(0.857f, -0.514f, 0.010f, 0.32f, 9.425f),
        floatArrayOf(0.196f, 0.981f, 0.004f, 0.18f, 12.566f)
    )
    const val TSUNAMI_DIR_X = 0.92f
    const val TSUNAMI_DIR_Z = 0.39f
    const val RIDGE_WIDTH = 26f
    const val TROUGH_WIDTH = 30f
    const val TROUGH_AHEAD = 45f
    const val TRAIN_SPAN = 240f

    private fun sq(v: Float) = v * v

    fun height(x: Float, z: Float, t: Float, sea: Float, tsunami: Float, center: Float): Float {
        val amp = sea * 3f
        val spd = 0.6f + 0.9f * sea
        var h = 0f
        for (w in WAVES) {
            val k = 6.2831853f / w[3]
            h += w[2] * amp * sin(k * (w[0] * x + w[1] * z) - w[4] * spd * t)
        }
        if (tsunami > 0f) {
            val s = TSUNAMI_DIR_X * x + TSUNAMI_DIR_Z * z
            for (k in -1..1) {
                val c = center + k * TRAIN_SPAN
                h += tsunami * (exp(-sq((s - c) / RIDGE_WIDTH)) - 0.25f * exp(-sq((s - c - TROUGH_AHEAD) / TROUGH_WIDTH)))
            }
        }
        return h
    }

    fun slope(x: Float, z: Float, t: Float, sea: Float, tsunami: Float, center: Float): Pair<Float, Float> {
        val e = 0.02f
        val hx = height(x + e, z, t, sea, tsunami, center) - height(x - e, z, t, sea, tsunami, center)
        val hz = height(x, z + e, t, sea, tsunami, center) - height(x, z - e, t, sea, tsunami, center)
        return Pair(hx / (2f * e), hz / (2f * e))
    }

    fun ridgeFactor(x: Float, z: Float, center: Float): Float {
        val s = TSUNAMI_DIR_X * x + TSUNAMI_DIR_Z * z
        return exp(-sq((s - center) / RIDGE_WIDTH))
    }
}
