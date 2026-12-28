package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class WaterRuntimeTest {
    @Test fun gameplayQueryDoesNotRequireRendererAndUsesAbsoluteLevel() {
        val state = WaterState(
            level = 2f,
            seaState = 0f,
            tsunamiAmplitude = 0f,
            simulationTimeSeconds = 4.0
        )
        val first = state.sample(12f, -8f)
        val second = state.sample(12f, -8f)

        assertEquals(2f, first.surfaceHeight, 1e-6f)
        assertEquals(first.surfaceHeight, second.surfaceHeight, 0f)
        assertEquals(first.verticalVelocity, second.verticalVelocity, 0f)
    }

    @Test fun fixedStepAccumulatesPartialFramesWithoutAdvancingEarly() {
        val runtime = WaterRuntime(
            initialState = WaterState(tsunamiCenter = 0f, tsunamiCenterVelocity = 6f),
            fixedDeltaSeconds = 0.1f,
            maxCatchUpSteps = 4
        )

        assertEquals(0, runtime.advance(0.05f))
        assertEquals(0.0, runtime.state.simulationTimeSeconds, 0.0)
        assertEquals(0.5f, runtime.interpolationAlpha, 1e-5f)

        assertEquals(1, runtime.advance(0.05f))
        assertEquals(0.1, runtime.state.simulationTimeSeconds, 1e-7)
        assertEquals(0.6f, runtime.state.tsunamiCenter, 1e-6f)
        assertEquals(0f, runtime.interpolationAlpha, 1e-5f)
    }

    @Test fun largeFrameDeltaIsBoundedAndDroppedTimeIsObservable() {
        val runtime = WaterRuntime(fixedDeltaSeconds = 0.02f, maxCatchUpSteps = 3)

        assertEquals(3, runtime.advance(1f))
        assertEquals(0.06, runtime.state.simulationTimeSeconds, 1e-7)
        assertEquals(0.94, runtime.droppedTimeSeconds, 1e-6)
        assertTrue(runtime.interpolationAlpha in 0f..1f)
    }

    @Test fun invalidOrNegativeFrameDeltaDoesNotChangeState() {
        val runtime = WaterRuntime()
        val initial = runtime.state

        assertEquals(0, runtime.advance(Float.NaN))
        assertEquals(0, runtime.advance(Float.POSITIVE_INFINITY))
        assertEquals(0, runtime.advance(-1f))
        assertEquals(initial, runtime.state)
    }

    @Test fun resetClearsAccumulatorAndRestoresNewSnapshot() {
        val runtime = WaterRuntime(fixedDeltaSeconds = 0.1f)
        runtime.advance(0.05f)
        runtime.advance(0.5f)
        val replacement = WaterState(level = 1.25f, simulationTimeSeconds = 8.0)

        runtime.reset(replacement)

        assertEquals(replacement.normalized(), runtime.state)
        assertEquals(0f, runtime.interpolationAlpha, 0f)
        assertEquals(0.0, runtime.droppedTimeSeconds, 0.0)
        assertEquals(0, runtime.advance(0.05f))
        assertEquals(8.0, runtime.state.simulationTimeSeconds, 0.0)
    }

    @Test fun stateNormalizationKeepsQueriesFinite() {
        val sample = WaterState(
            level = Float.NaN,
            seaState = Float.POSITIVE_INFINITY,
            tsunamiAmplitude = Float.NaN,
            tsunamiCenter = Float.NaN,
            tsunamiCenterVelocity = Float.POSITIVE_INFINITY,
            simulationTimeSeconds = Double.NaN
        ).sample(0f, 0f)

        assertTrue(sample.surfaceHeight.isFinite())
        assertTrue(sample.verticalVelocity.isFinite())
        assertTrue(sample.normalX.isFinite() && sample.normalY.isFinite() && sample.normalZ.isFinite())
        assertTrue(abs(sample.normalY) > 0f)
    }
}