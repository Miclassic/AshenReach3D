package com.ella.ai

import kotlin.math.sqrt

/**
 * Grappling hook: ballistic flight of the hook, Verlet cord between player and anchor,
 * then reeling that pulls the player along the cord with real tension. Emits physical
 * events (metal attach, reel complete) so sound stays frame-synchronised with contact.
 */
class GrappleHook {
    enum class Phase { IDLE, FLYING, REELING }
    sealed class Event {
        object Attached : Event()
        object Completed : Event()
    }

    var phase = Phase.IDLE
        private set
    val rope = VerletRope(16)
    var hookX = 0f; var hookY = 0f; var hookZ = 0f
    var anchorX = 0f; var anchorY = 0f; var anchorZ = 0f
    val events = mutableListOf<Event>()
    private var vX = 0f; private var vY = 0f; private var vZ = 0f
    private var flightTime = 0f

    fun throwTo(px: Float, py: Float, pz: Float, ax: Float, ay: Float, az: Float) {
        if (phase != Phase.IDLE) return
        anchorX = ax; anchorY = ay; anchorZ = az
        hookX = px; hookY = py; hookZ = pz
        val dx = ax - px; val dy = ay - py; val dz = az - pz
        val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.1f)
        vX = dx / len * 18f; vY = dy / len * 18f; vZ = dz / len * 18f
        rope.pinFirst = true; rope.pinLast = false
        rope.reset(px, py, pz, hookX, hookY, hookZ)
        flightTime = 0f
        phase = Phase.FLYING
    }

    fun cancel() {
        phase = Phase.IDLE
    }

    /** Returns pull acceleration for the player while reeling, null otherwise. */
    fun step(dt: Float, px: Float, py: Float, pz: Float): FloatArray? {
        val h = dt.coerceIn(0.001f, 0.033f)
        when (phase) {
            Phase.IDLE -> return null
            Phase.FLYING -> {
                flightTime += h
                vY -= 9.81f * 0.35f * h
                hookX += vX * h; hookY += vY * h; hookZ += vZ * h
                rope.setEnds(px, py, pz, hookX, hookY, hookZ)
                rope.step(h)
                val dx = anchorX - hookX; val dy = anchorY - hookY; val dz = anchorZ - hookZ
                if (sqrt(dx * dx + dy * dy + dz * dz) < 0.6f) {
                    phase = Phase.REELING
                    rope.pinLast = true
                    rope.setEnds(px, py, pz, anchorX, anchorY, anchorZ)
                    events.add(Event.Attached)
                } else if (flightTime > 3f || hookY < -2f) {
                    phase = Phase.IDLE
                }
                return null
            }
            Phase.REELING -> {
                rope.restTotal = (rope.restTotal - 6f * h).coerceAtLeast(1.2f)
                rope.setEnds(px, py, pz, anchorX, anchorY, anchorZ)
                rope.step(h)
                val dx = anchorX - px; val dy = anchorY - py; val dz = anchorZ - pz
                val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.1f)
                if (len < 0.9f) {
                    phase = Phase.IDLE
                    events.add(Event.Completed)
                    return null
                }
                val pull = (6f + rope.tension * 10f).coerceAtMost(26f)
                return floatArrayOf(dx / len * pull, dy / len * pull, dz / len * pull)
            }
        }
    }
}
