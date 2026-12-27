package com.ella.ai

import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingBodyPhysicsTest {
    private val calm = FloatingBodyPhysics.Water(0f, 0.33f, 0f, -160f)

    @Test fun raftFloatsAtBuoyancyEquilibrium() {
        val p = FloatingBodyPhysics()
        for (i in 0 until 600) p.step(1f / 60f, 0f, 0f, false, calm, i / 60f)
        assertTrue("raftY=${p.raftY}", p.raftY in 0.0f..0.45f)
        assertTrue(p.onRaft)
    }

    @Test fun avatarLagsBehindMovedRaftByInertia() {
        val p = FloatingBodyPhysics()
        for (i in 0 until 300) p.step(1f / 60f, 0f, 0f, false, calm, i / 60f)
        p.raftX += 1f
        for (i in 0 until 5) p.step(1f / 60f, 0f, 0f, false, calm, 5f + i / 60f)
        assertTrue("lag=${p.raftX - p.avX}", p.raftX - p.avX > 0.05f)
    }

    @Test fun crestWashesLowPlayerAwayFromRaft() {
        val p = FloatingBodyPhysics()
        p.avX = 3f; p.avZ = 3f; p.avY = 0f
        val crest = FloatingBodyPhysics.Water(-0.35f, 0.8f, 9f, 3f * WaterMath.TSUNAMI_DIR_X + 3f * WaterMath.TSUNAMI_DIR_Z)
        p.step(1f / 60f, 0f, 0f, false, crest, 0f)
        assertTrue(p.washed)
    }

    @Test fun wadingDepthReportsSubmergedFeet() {
        val p = FloatingBodyPhysics()
        p.avX = 3f; p.avZ = 3f; p.avY = -0.13f
        p.step(1f / 60f, 0f, 0f, false, calm, 0f)
        assertTrue(p.wadingDepth > 0f)
    }
}
