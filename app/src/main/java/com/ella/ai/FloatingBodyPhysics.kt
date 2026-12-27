package com.ella.ai

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Physical contact events emitted on the exact frame they happen, for frame-synced audio. */
sealed class PhysEvent {
    data class WaveImpact(val strength: Float) : PhysEvent()
    object Footstep : PhysEvent()
}

/**
 * Buoyancy and inertia of the metal raft (four white air pontoons) and of the player's
 * physical body standing on it. Wave height/slope come from WaterMath, the CPU mirror of
 * the water shader, so the forces match what the player sees.
 *
 * The raft is a rigid body: vertical buoyancy springs at the pontoon points produce heave,
 * pitch and roll; the avatar is a separate mass coupled to the deck by a contact spring,
 * so it lags behind the raft by inertia instead of being glued to it.
 */
class FloatingBodyPhysics {
    data class Water(val level: Float, val sea: Float, val tsunami: Float, val center: Float)

    var raftX = 0f; var raftY = -0.1f; var raftZ = 0f
    var raftPitch = 0f; var raftRoll = 0f
    var avX = 0f; var avY = 0.6f; var avZ = 0f
    var onRaft = true
    var washed = false
    var wadingDepth = 0f
    val events = mutableListOf<PhysEvent>()

    private var raftVY = 0f; private var raftWX = 0f; private var raftWZ = 0f
    private var raftVX = 0f; private var raftVZ = 0f
    private var avVX = 0f; private var avVY = 0f; private var avVZ = 0f
    private val prevSub = FloatArray(4)
    private var lastImpact = -1f
    private var stepPhase = 0f

    companion object {
        const val RAFT_MASS = 90f
        const val AVATAR_MASS = 55f
        const val DECK_HALF_X = 1.1f
        const val DECK_HALF_Z = 0.8f
        const val DECK_TOP = 0.18f
        const val PONTOON_DROP = 0.30f
        const val AVATAR_HALF = 0.6f
        const val SEABED = -0.58f
        const val TOWER_X = 6f
        const val TOWER_Z = 6f
        const val TOWER_TOP = 3.0f
        private const val G = 9.81f
        private const val BUOY_K = 2600f
        private const val BUOY_DAMP = 180f
        private val PONTOONS = arrayOf(
            floatArrayOf(0.95f, 0.65f), floatArrayOf(-0.95f, 0.65f),
            floatArrayOf(0.95f, -0.65f), floatArrayOf(-0.95f, -0.65f)
        )
    }

    fun reset() {
        raftX = 0f; raftY = -0.1f; raftZ = 0f
        raftPitch = 0f; raftRoll = 0f
        raftVY = 0f; raftWX = 0f; raftWZ = 0f; raftVX = 0f; raftVZ = 0f
        avX = 0f; avY = 0.6f; avZ = 0f
        avVX = 0f; avVY = 0f; avVZ = 0f
        onRaft = true; washed = false; wadingDepth = 0f
        prevSub.fill(0f); lastImpact = -1f; stepPhase = 0f
        events.clear()
    }

    fun step(dt: Float, inX: Float, inZ: Float, w: Water, t: Float,
             hookAX: Float = 0f, hookAY: Float = 0f, hookAZ: Float = 0f) {
        val h = dt.coerceIn(0.001f, 0.033f)

        var forceY = -RAFT_MASS * G
        var torqueX = 0f
        var torqueZ = 0f
        var submerged = 0f
        for (i in PONTOONS.indices) {
            val p = PONTOONS[i]
            val px = raftX + p[0]
            val pz = raftZ + p[1]
            val py = raftY - PONTOON_DROP - raftPitch * p[1] + raftRoll * p[0]
            val surf = w.level + WaterMath.height(px, pz, t, w.sea, w.tsunami, w.center)
            val sub = (surf - py).coerceIn(0f, 0.6f)
            submerged += sub
            val relV = raftVY - raftWX * p[1] + raftWZ * p[0]
            if (prevSub[i] <= 0f && sub > 0f && relV < -0.25f && t - lastImpact > 0.2f) {
                lastImpact = t
                events.add(PhysEvent.WaveImpact(min(1f, -relV / 3f)))
            }
            prevSub[i] = sub
            val f = BUOY_K * sub - (if (sub > 0f) BUOY_DAMP * relV else 0f)
            forceY += f
            torqueX += -p[1] * f
            torqueZ += p[0] * f
        }
        val (sx, sz) = WaterMath.slope(raftX, raftZ, t, w.sea, w.tsunami, w.center)
        val ridge = WaterMath.ridgeFactor(raftX, raftZ, w.center)
        val wash = w.tsunami * ridge
        val forceX = -sx * G * submerged * 12f + WaterMath.TSUNAMI_DIR_X * wash * 260f - raftVX * 40f
        val forceZ = -sz * G * submerged * 12f + WaterMath.TSUNAMI_DIR_Z * wash * 260f - raftVZ * 40f
        raftVY += forceY / RAFT_MASS * h
        raftVY *= 1f - 0.4f * h
        raftY += raftVY * h
        raftWX += (torqueX / 70f - raftWX * 2.2f) * h
        raftWZ += (torqueZ / 90f - raftWZ * 2.2f) * h
        raftPitch = (raftPitch + raftWX * h).coerceIn(-0.45f, 0.45f)
        raftRoll = (raftRoll + raftWZ * h).coerceIn(-0.45f, 0.45f)
        raftVX += forceX / RAFT_MASS * h
        raftVZ += forceZ / RAFT_MASS * h
        raftX += raftVX * h
        raftZ += raftVZ * h

        val deckY = raftY + DECK_TOP
        onRaft = abs(avX - raftX) < DECK_HALF_X - 0.1f && abs(avZ - raftZ) < DECK_HALF_Z - 0.1f &&
            avY > raftY - 0.2f && avY < raftY + 1.4f
        val surfAtAvatar = w.level + WaterMath.height(avX, avZ, t, w.sea, w.tsunami, w.center)
        wadingDepth = max(0f, surfAtAvatar - (avY - AVATAR_HALF))
        val slowdown = if (!onRaft && wadingDepth > 0.05f) 1f / (1f + 1.8f * wadingDepth) else 1f
        val speed = 2.2f * slowdown
        avVX += (inX * speed - avVX) * min(1f, 8f * h)
        avVZ += (inZ * speed - avVZ) * min(1f, 8f * h)
        if (onRaft && hypot(inX, inZ) > 0.2f) {
            stepPhase += speed * h / 0.7f
            if (stepPhase >= 1f) {
                stepPhase -= 1f
                events.add(PhysEvent.Footstep)
            }
        }

        if (onRaft) {
            // Contact spring: the body has its own mass and lags the rocking deck.
            avVX += ((raftX - avX) * 40f - avVX * 8f) * h
            avVZ += ((raftZ - avZ) * 40f - avVZ * 8f) * h
            avVY += ((deckY + AVATAR_HALF - avY) * 90f - avVY * 12f) * h
        } else {
            val ridgeAv = WaterMath.ridgeFactor(avX, avZ, w.center)
            val washAv = w.tsunami * ridgeAv
            avVX += (-sx * G * wadingDepth * 0.8f + WaterMath.TSUNAMI_DIR_X * washAv * 6f) * h
            avVZ += (-sz * G * wadingDepth * 0.8f + WaterMath.TSUNAMI_DIR_Z * washAv * 6f) * h
            avVY += (-G + min(wadingDepth, 1.2f) * 14f) * h
            val floorY = SEABED + AVATAR_HALF
            if (avY < floorY) { avY = floorY; avVY = max(0f, avVY) }
            if (washAv > 3f && avY < TOWER_TOP - 0.4f) washed = true
        }
        avVX += hookAX * h
        avVY += hookAY * h
        avVZ += hookAZ * h
        avX += avVX * h
        avY += avVY * h
        avZ += avVZ * h
    }
}
