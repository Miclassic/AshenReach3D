package com.ella.ai

import kotlin.math.sqrt

/**
 * Position-based (Verlet) rope: mass points with distance constraints, optional pinned
 * ends. Used for the grappling hook cord so tension, sag and swing are physical.
 */
class VerletRope(val segments: Int) {
    val count = segments + 1
    val x = FloatArray(count)
    val y = FloatArray(count)
    val z = FloatArray(count)
    private val px = FloatArray(count)
    private val py = FloatArray(count)
    private val pz = FloatArray(count)
    var restTotal = 4f
    var tension = 0f
        private set
    var pinFirst = true
    var pinLast = false

    fun reset(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float) {
        restTotal = sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay) + (bz - az) * (bz - az)).coerceAtLeast(0.5f)
        for (i in 0 until count) {
            val u = i.toFloat() / segments
            x[i] = ax + (bx - ax) * u; y[i] = ay + (by - ay) * u; z[i] = az + (bz - az) * u
            px[i] = x[i]; py[i] = y[i]; pz[i] = z[i]
        }
        tension = 0f
    }

    fun setEnds(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float) {
        if (pinFirst) { x[0] = ax; y[0] = ay; z[0] = az; px[0] = ax; py[0] = ay; pz[0] = az }
        if (pinLast) {
            val n = count - 1
            x[n] = bx; y[n] = by; z[n] = bz; px[n] = bx; py[n] = by; pz[n] = bz
        }
    }

    fun step(dt: Float) {
        val h = dt.coerceIn(0.001f, 0.033f)
        val damp = 0.985f
        for (i in 0 until count) {
            if ((i == 0 && pinFirst) || (i == count - 1 && pinLast)) continue
            val vx = (x[i] - px[i]) * damp
            val vy = (y[i] - py[i]) * damp
            val vz = (z[i] - pz[i]) * damp
            px[i] = x[i]; py[i] = y[i]; pz[i] = z[i]
            x[i] += vx; y[i] += vy - 9.81f * 0.6f * h * h; z[i] += vz
        }
        val rest = restTotal / segments
        var worst = 0f
        for (iteration in 0 until 8) {
            for (i in 0 until segments) {
                val j = i + 1
                val dx = x[j] - x[i]; val dy = y[j] - y[i]; val dz = z[j] - z[i]
                val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6f)
                if (iteration == 0) worst = maxOf(worst, (len - rest) / rest)
                val diff = (len - rest) / len
                val iFixed = (i == 0 && pinFirst)
                val jFixed = (j == count - 1 && pinLast)
                val wi = if (iFixed) 0f else if (jFixed) 1f else 0.5f
                val wj = if (jFixed) 0f else if (iFixed) 1f else 0.5f
                x[i] += dx * diff * wi; y[i] += dy * diff * wi; z[i] += dz * diff * wi
                x[j] -= dx * diff * wj; y[j] -= dy * diff * wj; z[j] -= dz * diff * wj
            }
        }
        tension = worst.coerceAtLeast(0f)
    }
}
