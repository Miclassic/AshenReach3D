package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterMathTest {
    @Test fun calmSeaWithoutTsunamiIsGlass() {
        assertEquals(0f, WaterMath.height(3f, -2f, 7f, 0f, 0f, -160f), 1e-6f)
    }

    @Test fun tsunamiRidgeIsHigherThanFarWater() {
        val center = 0f
        val atRidge = WaterMath.height(0f, 0f, 0f, 0f, 9f, center)
        val far = WaterMath.height(80f, 0f, 0f, 0f, 9f, center)
        assertTrue(atRidge > 5f)
        assertTrue(far < 1f)
    }

    @Test fun troughAheadOfCrestRecedesWater() {
        // Trough centre sits 45 m ahead of the ridge along the travel axis.
        val x = 45f * WaterMath.TSUNAMI_DIR_X
        val z = 45f * WaterMath.TSUNAMI_DIR_Z
        val h = WaterMath.height(x, z, 0f, 0f, 9f, 0f)
        assertTrue(h < 0f)
    }

    @Test fun heightIsContinuousInTime() {
        val a = WaterMath.height(1f, 2f, 10f, 0.7f, 6f, 20f)
        val b = WaterMath.height(1f, 2f, 10.001f, 0.7f, 6f, 20f)
        assertTrue(kotlin.math.abs(a - b) < 0.05f)
    }
}
