package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VerletRopeTest {
    @Test fun constraintsKeepSegmentLength() {
        val rope = VerletRope(12)
        rope.pinFirst = true
        rope.pinLast = false
        rope.reset(0f, 1f, 0f, 4f, 1f, 0f)
        for (i in 0 until 120) {
            rope.setEnds(0f, 1f, 0f, 4f, 1f, 0f)
            rope.step(1f / 60f)
        }
        val rest = rope.restTotal / rope.segments
        for (i in 0 until rope.segments) {
            val dx = rope.x[i + 1] - rope.x[i]
            val dy = rope.y[i + 1] - rope.y[i]
            val dz = rope.z[i + 1] - rope.z[i]
            val len = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
            assertTrue("segment $len vs $rest", kotlin.math.abs(len - rest) < rest * 0.05f)
        }
    }

    @Test fun freeEndSagsBelowTheLine() {
        val rope = VerletRope(12)
        rope.pinFirst = true
        rope.pinLast = false
        rope.reset(0f, 1f, 0f, 4f, 1f, 0f)
        for (i in 0 until 120) {
            rope.setEnds(0f, 1f, 0f, 4f, 1f, 0f)
            rope.step(1f / 60f)
        }
        assertTrue(rope.y[6] < 1f)
    }
}

class GrappleHookTest {
    @Test fun hookAttachesAndEmitsMetalContact() {
        val hook = GrappleHook()
        hook.throwTo(0f, 0.6f, 0f, 6f, 3.15f, 6f)
        var attached = false
        for (i in 0 until 240) {
            hook.step(1f / 60f, 0f, 0.6f, 0f)
            if (hook.events.any { it is GrappleHook.Event.Attached }) attached = true
        }
        assertTrue(attached)
        assertEquals(GrappleHook.Phase.REELING, hook.phase)
    }

    @Test fun reelingReturnsPullTowardAnchor() {
        val hook = GrappleHook()
        hook.throwTo(0f, 0.6f, 0f, 6f, 3.15f, 6f)
        var pull: FloatArray? = null
        for (i in 0 until 240) {
            pull = hook.step(1f / 60f, 0f, 0.6f, 0f)
        }
        assertTrue(pull != null)
        assertTrue(pull!![0] > 0f && pull!![2] > 0f)
    }
}

class SoundPresetsTest {
    @Test fun wavHeaderIsRiffWave() {
        val bytes = SoundPresets.wav(SoundPresets.metalClang())
        assertEquals('R'.code.toByte(), bytes[0])
        assertEquals('I'.code.toByte(), bytes[1])
        assertEquals('F'.code.toByte(), bytes[2])
        assertEquals('F'.code.toByte(), bytes[3])
        assertEquals('W'.code.toByte(), bytes[8])
        assertEquals(44 + SoundPresets.metalClang().size * 2, bytes.size)
    }

    @Test fun ambienceLoopHasNoSeamClick() {
        val loop = SoundPresets.ambienceLoop()
        assertTrue(kotlin.math.abs(loop.last() - loop.first()) < 0.05f)
    }

    @Test fun presetsStayInsideSampleRange() {
        for (samples in listOf(SoundPresets.metalClang(), SoundPresets.waveSlap(),
            SoundPresets.footstepMetal(), SoundPresets.ropeCreak(), SoundPresets.ambienceLoop())) {
            assertTrue(samples.all { it >= -1f && it <= 1f })
        }
    }
}
