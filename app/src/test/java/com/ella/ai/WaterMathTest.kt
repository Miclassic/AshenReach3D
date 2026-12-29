package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class WaterMathTest {
    @Test fun calmSeaWithoutTsunamiIsGlass() {
        assertEquals(0f, WaterMath.height(3f, -2f, 7f, 0f, 0f, -160f), 1e-6f)
    }

    @Test fun tsunamiRidgeIsHigherThanFarWater() {
        val atRidge = WaterMath.height(0f, 0f, 0f, 0f, 9f, 0f)
        val far = WaterMath.height(80f, 0f, 0f, 0f, 9f, 0f)
        assertTrue(atRidge > 5f)
        assertTrue(far < 1f)
    }

    @Test fun troughAheadOfCrestRecedesWater() {
        val x = 45f * WaterMath.TSUNAMI_DIR_X
        val z = 45f * WaterMath.TSUNAMI_DIR_Z
        assertTrue(WaterMath.height(x, z, 0f, 0f, 9f, 0f) < 0f)
    }

    @Test fun heightIsContinuousInTime() {
        val a = WaterMath.height(1f, 2f, 10f, 0.7f, 6f, 20f)
        val b = WaterMath.height(1f, 2f, 10.001f, 0.7f, 6f, 20f)
        assertTrue(abs(a - b) < 0.05f)
    }

    @Test fun sampleReturnsAbsoluteHeightAndUnitNormal() {
        val sample = WaterMath.sample(2.5f, -4f, 3f, -0.35f, 0.7f, 4f, 10f)
        assertEquals(-0.35f + WaterMath.height(2.5f, -4f, 3f, 0.7f, 4f, 10f), sample.surfaceHeight, 1e-6f)
        val normalLength = sqrt(sample.normalX * sample.normalX + sample.normalY * sample.normalY + sample.normalZ * sample.normalZ)
        assertEquals(1f, normalLength, 1e-5f)
        assertTrue(sample.normalY > 0f)
    }

    @Test fun slopeUsesTheShaderCentralDifferenceStep() {
        val x = 1.2f; val z = -0.8f; val t = 5f; val sea = 0.6f; val tsunami = 3f; val center = 12f
        val e = WaterMath.SLOPE_STEP
        val expectedX = (WaterMath.height(x + e, z, t, sea, tsunami, center) - WaterMath.height(x - e, z, t, sea, tsunami, center)) / (2f * e)
        val expectedZ = (WaterMath.height(x, z + e, t, sea, tsunami, center) - WaterMath.height(x, z - e, t, sea, tsunami, center)) / (2f * e)
        val slope = WaterMath.slope(x, z, t, sea, tsunami, center)
        assertEquals(expectedX, slope.first, 1e-6f)
        assertEquals(expectedZ, slope.second, 1e-6f)
    }

    @Test fun analyticVerticalVelocityMatchesTimeDifferenceIncludingMovingTsunami() {
        val x = 8f; val z = -3f; val t = 12f; val sea = 0.72f; val tsunami = 7f; val center = 18f
        val centerSpeed = WaterMath.DEFAULT_TSUNAMI_CENTER_SPEED
        val dt = 0.001f
        val before = WaterMath.height(x, z, t - dt, sea, tsunami, center - centerSpeed * dt)
        val after = WaterMath.height(x, z, t + dt, sea, tsunami, center + centerSpeed * dt)
        val finiteDifference = (after - before) / (2f * dt)
        val analytic = WaterMath.verticalVelocity(x, z, t, sea, tsunami, center, centerSpeed)
        assertEquals(finiteDifference, analytic, 0.08f)
    }

    @Test fun nonFiniteInputsRemainFinite() {
        val sample = WaterMath.sample(0f, 0f, Float.NaN, 0f, 0.5f, 4f, Float.POSITIVE_INFINITY)
        assertTrue(sample.surfaceHeight.isFinite())
        assertTrue(sample.verticalVelocity.isFinite())
        assertTrue(sample.normalX.isFinite() && sample.normalY.isFinite() && sample.normalZ.isFinite())
    }
}
