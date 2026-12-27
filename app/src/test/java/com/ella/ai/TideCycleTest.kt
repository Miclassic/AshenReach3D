package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TideCycleTest {
    @Test fun calmPhaseHasNoTsunami() {
        val s = TideCycle.at(10f, 0.33f, -0.35f)
        assertEquals("Штиль", s.phase)
        assertEquals(0f, s.tsunami, 0f)
        assertEquals(-0.35f, s.level, 1e-6f)
    }

    @Test fun recedeLowersLevelAndRaisesTsunami() {
        val s = TideCycle.at(108f, 0.33f, -0.35f)
        assertEquals("Вода отступает", s.phase)
        assertTrue(s.level < -0.35f)
        assertTrue(s.tsunami > 0f)
    }

    @Test fun crestCarriesFullHeight() {
        val s = TideCycle.at(144f, 0.33f, -0.35f)
        assertEquals("Гребень!", s.phase)
        assertEquals(TideCycle.CREST_HEIGHT, s.tsunami, 0f)
    }

    @Test fun parametersStayInBoundsAcrossWholeCycle() {
        for (i in 0 until 180) {
            val s = TideCycle.at(i.toFloat(), 0.33f, -0.35f)
            assertTrue(s.sea in 0f..1f)
            assertTrue(s.tsunami in 0f..TideCycle.CREST_HEIGHT)
            assertTrue(s.level in -1.5f..0.5f)
            assertTrue(s.secondsToCrest > 0f)
        }
    }
}
