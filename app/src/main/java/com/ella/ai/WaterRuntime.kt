package com.ella.ai

/**
 * Immutable gameplay-facing water configuration and simulation snapshot.
 *
 * This API is deliberately independent of Vulkan and can be queried by physics,
 * character and world-simulation code without touching the renderer.
 */
data class WaterState(
    val level: Float = WaterSurface.DEFAULT_LEVEL,
    val seaState: Float = WaterSurface.DEFAULT_SEA,
    val tsunamiAmplitude: Float = 0f,
    val tsunamiCenter: Float = -160f,
    val tsunamiCenterVelocity: Float = WaterMath.DEFAULT_TSUNAMI_CENTER_SPEED,
    val simulationTimeSeconds: Double = 0.0
) {
    /** Replace invalid external values with safe defaults before simulation or queries. */
    fun normalized(): WaterState = copy(
        level = WaterSurface.sanitizeLevel(level),
        seaState = WaterSurface.sanitizeSea(seaState),
        tsunamiAmplitude = WaterSurface.sanitizeTsunami(tsunamiAmplitude),
        tsunamiCenter = if (tsunamiCenter.isFinite()) tsunamiCenter else -160f,
        tsunamiCenterVelocity = if (tsunamiCenterVelocity.isFinite()) tsunamiCenterVelocity else 0f,
        simulationTimeSeconds = if (simulationTimeSeconds.isFinite() && simulationTimeSeconds >= 0.0) {
            simulationTimeSeconds
        } else {
            0.0
        }
    )

    /** Deterministic world-space surface query for this exact state snapshot. */
    fun sample(x: Float, z: Float): WaterSample {
        val safe = normalized()
        val time = safe.simulationTimeSeconds.toFloat().let { if (it.isFinite()) it else 0f }
        return WaterMath.sample(
            x = x,
            z = z,
            t = time,
            level = safe.level,
            sea = safe.seaState,
            tsunami = safe.tsunamiAmplitude,
            center = safe.tsunamiCenter,
            centerVelocity = safe.tsunamiCenterVelocity
        )
    }
}

/**
 * Small deterministic fixed-step clock for gameplay water state.
 *
 * A caller owns and advances this runtime from its simulation loop. It is not tied
 * to frame rendering; rendering may read [state] and [interpolationAlpha] separately.
 * Excess frame time beyond maxCatchUpSteps is discarded and counted to prevent a
 * spiral of death after pauses or long stalls.
 */
class WaterRuntime(
    initialState: WaterState = WaterState(),
    val fixedDeltaSeconds: Float = 1f / 60f,
    val maxCatchUpSteps: Int = 5
) {
    init {
        require(fixedDeltaSeconds.isFinite() && fixedDeltaSeconds > 0f) {
            "fixedDeltaSeconds must be finite and greater than zero"
        }
        require(maxCatchUpSteps > 0) { "maxCatchUpSteps must be greater than zero" }
    }

    var state: WaterState = initialState.normalized()
        private set

    var interpolationAlpha: Float = 0f
        private set

    var droppedTimeSeconds: Double = 0.0
        private set

    private var accumulatorSeconds = 0.0

    /** Advance by wall/simulation-loop delta; returns the number of fixed steps run. */
    fun advance(realDeltaSeconds: Float): Int {
        if (!realDeltaSeconds.isFinite() || realDeltaSeconds <= 0f) return 0

        val fixed = fixedDeltaSeconds.toDouble()
        val incoming = realDeltaSeconds.toDouble()
        val accepted = fixed * maxCatchUpSteps
        if (incoming > accepted) droppedTimeSeconds += incoming - accepted
        accumulatorSeconds += minOf(incoming, accepted)

        var steps = 0
        while (accumulatorSeconds + 1e-12 >= fixed && steps < maxCatchUpSteps) {
            val nextTime = state.simulationTimeSeconds + fixed
            val nextCenter = state.tsunamiCenter +
                state.tsunamiCenterVelocity * fixedDeltaSeconds
            state = state.copy(
                simulationTimeSeconds = nextTime,
                tsunamiCenter = nextCenter
            ).normalized()
            accumulatorSeconds -= fixed
            steps += 1
        }
        interpolationAlpha = (accumulatorSeconds / fixed).coerceIn(0.0, 1.0).toFloat()
        return steps
    }

    /** Change water parameters without resetting the fixed-step clock. */
    fun updateEnvironment(
        level: Float = state.level,
        seaState: Float = state.seaState,
        tsunamiAmplitude: Float = state.tsunamiAmplitude,
        tsunamiCenter: Float = state.tsunamiCenter,
        tsunamiCenterVelocity: Float = state.tsunamiCenterVelocity
    ) {
        state = state.copy(
            level = level,
            seaState = seaState,
            tsunamiAmplitude = tsunamiAmplitude,
            tsunamiCenter = tsunamiCenter,
            tsunamiCenterVelocity = tsunamiCenterVelocity
        ).normalized()
    }

    /** Query the latest committed fixed-step state, never an interpolated render state. */
    fun sample(x: Float, z: Float): WaterSample = state.sample(x, z)

    /** Start a new simulation timeline and clear any accumulated frame remainder. */
    fun reset(nextState: WaterState = WaterState()) {
        state = nextState.normalized()
        accumulatorSeconds = 0.0
        interpolationAlpha = 0f
        droppedTimeSeconds = 0.0
    }
}