package com.ella.ai

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Camera-independent CPU water profile used by future gameplay queries.
 * Vulkan mirrors this profile when render-only detail fade is 1 and raft depression is disabled.
 */
data class WaterSample(
    val surfaceHeight: Float,
    val displacement: Float,
    val slopeX: Float,
    val slopeZ: Float,
    val normalX: Float,
    val normalY: Float,
    val normalZ: Float,
    val verticalVelocity: Float,
    val tsunamiRidgeFactor: Float
)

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
    const val SLOPE_STEP = 0.02f
    const val DEFAULT_TSUNAMI_CENTER_SPEED = 14f

    private fun sq(v: Float) = v * v
    private fun safeTime(value: Float) = if (value.isFinite()) value else 0f
    private fun safeCenter(value: Float) = if (value.isFinite()) value else -160f

    /** Vertical displacement relative to the configured base water level. */
    fun height(x: Float, z: Float, t: Float, sea: Float, tsunami: Float, center: Float): Float {
        val safeSea = WaterSurface.sanitizeSea(sea)
        val safeTsunami = WaterSurface.sanitizeTsunami(tsunami)
        val time = safeTime(t)
        val waveCenter = safeCenter(center)
        val amp = safeSea * 3f
        val speed = 0.6f + 0.9f * safeSea
        var h = 0f
        for (wave in WAVES) {
            val k = 6.2831853f / wave[3]
            h += wave[2] * amp * sin(k * (wave[0] * x + wave[1] * z) - wave[4] * speed * time)
        }
        if (safeTsunami > 0f) {
            val s = TSUNAMI_DIR_X * x + TSUNAMI_DIR_Z * z
            for (offset in -1..1) {
                val crest = waveCenter + offset * TRAIN_SPAN
                h += safeTsunami * (
                    exp(-sq((s - crest) / RIDGE_WIDTH)) -
                        0.25f * exp(-sq((s - crest - TROUGH_AHEAD) / TROUGH_WIDTH))
                    )
            }
        }
        return h
    }

    /** Surface gradient using the same central-difference step as water.vert. */
    fun slope(x: Float, z: Float, t: Float, sea: Float, tsunami: Float, center: Float): Pair<Float, Float> {
        val e = SLOPE_STEP
        val hx = height(x + e, z, t, sea, tsunami, center) - height(x - e, z, t, sea, tsunami, center)
        val hz = height(x, z + e, t, sea, tsunami, center) - height(x, z - e, t, sea, tsunami, center)
        return Pair(hx / (2f * e), hz / (2f * e))
    }

    /** Analytic vertical surface velocity; centerVelocity is in world units per second. */
    fun verticalVelocity(
        x: Float, z: Float, t: Float, sea: Float, tsunami: Float, center: Float,
        centerVelocity: Float = 0f
    ): Float {
        val safeSea = WaterSurface.sanitizeSea(sea)
        val safeTsunami = WaterSurface.sanitizeTsunami(tsunami)
        val time = safeTime(t)
        val waveCenter = safeCenter(center)
        val centerSpeed = if (centerVelocity.isFinite()) centerVelocity else 0f
        val amp = safeSea * 3f
        val speed = 0.6f + 0.9f * safeSea
        var velocity = 0f

        for (wave in WAVES) {
            val k = 6.2831853f / wave[3]
            val phase = k * (wave[0] * x + wave[1] * z) - wave[4] * speed * time
            velocity -= wave[2] * amp * wave[4] * speed * cos(phase)
        }

        if (safeTsunami > 0f && centerSpeed != 0f) {
            val s = TSUNAMI_DIR_X * x + TSUNAMI_DIR_Z * z
            for (offset in -1..1) {
                val crest = waveCenter + offset * TRAIN_SPAN
                val ridgeDelta = s - crest
                val troughDelta = s - crest - TROUGH_AHEAD
                val ridge = exp(-sq(ridgeDelta / RIDGE_WIDTH))
                val trough = exp(-sq(troughDelta / TROUGH_WIDTH))
                val ridgeVelocity = ridge * 2f * ridgeDelta / (RIDGE_WIDTH * RIDGE_WIDTH) * centerSpeed
                val troughVelocity = trough * 2f * troughDelta / (TROUGH_WIDTH * TROUGH_WIDTH) * centerSpeed
                velocity += safeTsunami * (ridgeVelocity - 0.25f * troughVelocity)
            }
        }
        return velocity
    }

    /** Complete CPU surface query; this is not a rigid-body or fluid solver. */
    fun sample(
        x: Float, z: Float, t: Float, level: Float, sea: Float, tsunami: Float, center: Float,
        centerVelocity: Float = 0f
    ): WaterSample {
        val safeLevel = WaterSurface.sanitizeLevel(level)
        val displacement = height(x, z, t, sea, tsunami, center)
        val (slopeX, slopeZ) = slope(x, z, t, sea, tsunami, center)
        val normalLength = sqrt(slopeX * slopeX + 1f + slopeZ * slopeZ)
        return WaterSample(
            surfaceHeight = safeLevel + displacement,
            displacement = displacement,
            slopeX = slopeX,
            slopeZ = slopeZ,
            normalX = -slopeX / normalLength,
            normalY = 1f / normalLength,
            normalZ = -slopeZ / normalLength,
            verticalVelocity = verticalVelocity(x, z, t, sea, tsunami, center, centerVelocity),
            tsunamiRidgeFactor = ridgeFactor(x, z, center)
        )
    }

    fun ridgeFactor(x: Float, z: Float, center: Float): Float {
        val s = TSUNAMI_DIR_X * x + TSUNAMI_DIR_Z * z
        return exp(-sq((s - safeCenter(center)) / RIDGE_WIDTH))
    }
}
