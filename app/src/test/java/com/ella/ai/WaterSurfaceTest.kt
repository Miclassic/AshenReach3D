package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class WaterSurfaceTest {
    @Test fun keepsReasonableLevelUnchanged() {
        assertEquals(-0.35f, WaterSurface.sanitizeLevel(-0.35f), 0f)
        assertEquals(0f, WaterSurface.sanitizeLevel(0f), 0f)
        assertEquals(2.5f, WaterSurface.sanitizeLevel(2.5f), 0f)
    }

    @Test fun clampsLevelToSceneBounds() {
        assertEquals(WaterSurface.MAX_LEVEL, WaterSurface.sanitizeLevel(40f), 0f)
        assertEquals(WaterSurface.MIN_LEVEL, WaterSurface.sanitizeLevel(-40f), 0f)
        assertEquals(WaterSurface.MAX_LEVEL, WaterSurface.sanitizeLevel(Float.MAX_VALUE), 0f)
    }

    @Test fun fallsBackToDefaultForNonFiniteAgentValues() {
        assertEquals(WaterSurface.DEFAULT_LEVEL, WaterSurface.sanitizeLevel(Float.NaN), 0f)
        assertEquals(WaterSurface.DEFAULT_LEVEL, WaterSurface.sanitizeLevel(Float.POSITIVE_INFINITY), 0f)
        assertEquals(WaterSurface.DEFAULT_LEVEL, WaterSurface.sanitizeLevel(Float.NEGATIVE_INFINITY), 0f)
    }

    @Test fun defaultLevelStaysInsideBounds() {
        assertEquals(WaterSurface.DEFAULT_LEVEL, WaterSurface.sanitizeLevel(WaterSurface.DEFAULT_LEVEL), 0f)
    }

    @Test fun clampsSeaStateToCalmStormRange() {
        assertEquals(0f, WaterSurface.sanitizeSea(-1f), 0f)
        assertEquals(1f, WaterSurface.sanitizeSea(3f), 0f)
        assertEquals(0.5f, WaterSurface.sanitizeSea(0.5f), 0f)
        assertEquals(WaterSurface.DEFAULT_SEA, WaterSurface.sanitizeSea(Float.NaN), 0f)
    }

    @Test fun clampsTsunamiHeightToTwelveMetres() {
        assertEquals(0f, WaterSurface.sanitizeTsunami(-2f), 0f)
        assertEquals(WaterSurface.MAX_TSUNAMI, WaterSurface.sanitizeTsunami(50f), 0f)
        assertEquals(6f, WaterSurface.sanitizeTsunami(6f), 0f)
        assertEquals(0f, WaterSurface.sanitizeTsunami(Float.NaN), 0f)
    }
}
