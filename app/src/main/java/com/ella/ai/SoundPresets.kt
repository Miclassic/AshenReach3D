package com.ella.ai

import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Synthesised sound presets (16-bit mono WAV). No binary assets: presets are generated
 * deterministically so they can be unit-tested and re-tuned without art pipeline.
 * Playback is event-driven from physics contacts, never from timers.
 */
object SoundPresets {
    const val RATE = 22050

    fun wav(samples: FloatArray): ByteArray {
        val data = ByteArray(44 + samples.size * 2)
        fun put32(offset: Int, value: Int) {
            data[offset] = (value and 0xff).toByte()
            data[offset + 1] = (value shr 8 and 0xff).toByte()
            data[offset + 2] = (value shr 16 and 0xff).toByte()
            data[offset + 3] = (value shr 24 and 0xff).toByte()
        }
        fun put16(offset: Int, value: Int) {
            data[offset] = (value and 0xff).toByte()
            data[offset + 1] = (value shr 8 and 0xff).toByte()
        }
        "RIFF".forEachIndexed { i, c -> data[i] = c.code.toByte() }
        put32(4, 36 + samples.size * 2)
        "WAVE".forEachIndexed { i, c -> data[8 + i] = c.code.toByte() }
        "fmt ".forEachIndexed { i, c -> data[12 + i] = c.code.toByte() }
        put32(16, 16); put16(20, 1); put16(22, 1)
        put32(24, RATE); put32(28, RATE * 2); put16(32, 2); put16(34, 16)
        "data".forEachIndexed { i, c -> data[36 + i] = c.code.toByte() }
        put32(40, samples.size * 2)
        for (i in samples.indices) {
            val v = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
            put16(44 + i * 2, v)
        }
        return data
    }

    private fun lowpass(input: FloatArray, cutoff: Float): FloatArray {
        val rc = 1f / (2f * Math.PI.toFloat() * cutoff)
        val dt = 1f / RATE
        val alpha = dt / (rc + dt)
        val out = FloatArray(input.size)
        var prev = 0f
        for (i in input.indices) {
            prev += alpha * (input[i] - prev)
            out[i] = prev
        }
        return out
    }

    /** Metal-on-metal hook attach: inharmonic partials with fast decay plus impact noise. */
    fun metalClang(): FloatArray {
        val n = (RATE * 0.6f).toInt()
        val out = FloatArray(n)
        val partials = floatArrayOf(720f, 1080f, 1620f, 2400f, 3100f)
        val decays = floatArrayOf(9f, 11f, 13f, 16f, 19f)
        val rnd = Random(7)
        for (i in 0 until n) {
            val t = i.toFloat() / RATE
            var v = 0f
            for (p in partials.indices) v += sin(2f * Math.PI.toFloat() * partials[p] * t) * exp(-decays[p] * t) * 0.16f
            if (t < 0.008f) v += (rnd.nextFloat() * 2f - 1f) * 0.5f * (1f - t / 0.008f)
            out[i] = v
        }
        return out
    }

    /** Wave slap against the raft: low-passed noise burst with a low thump. */
    fun waveSlap(): FloatArray {
        val n = (RATE * 0.35f).toInt()
        val rnd = Random(11)
        val noise = FloatArray(n) { (rnd.nextFloat() * 2f - 1f) * exp(-it.toFloat() / RATE * 14f) }
        val filtered = lowpass(noise, 900f)
        for (i in 0 until n) {
            val t = i.toFloat() / RATE
            filtered[i] += sin(2f * Math.PI.toFloat() * 90f * t) * exp(-t * 18f) * 0.35f
        }
        return filtered
    }

    /** Slightly muffled boot on metal deck: low thud with a quiet metallic ring. */
    fun footstepMetal(): FloatArray {
        val n = (RATE * 0.12f).toInt()
        val out = FloatArray(n)
        val rnd = Random(3)
        for (i in 0 until n) {
            val t = i.toFloat() / RATE
            out[i] = sin(2f * Math.PI.toFloat() * 150f * t) * exp(-t * 30f) * 0.5f +
                sin(2f * Math.PI.toFloat() * 850f * t) * exp(-t * 45f) * 0.1f +
                (rnd.nextFloat() * 2f - 1f) * exp(-t * 60f) * 0.05f
        }
        return lowpass(out, 1400f)
    }

    /** Rope creak under tension: slow tremolo sweep with faint noise. */
    fun ropeCreak(): FloatArray {
        val n = (RATE * 0.3f).toInt()
        val out = FloatArray(n)
        val rnd = Random(5)
        var phase = 0f
        for (i in 0 until n) {
            val t = i.toFloat() / RATE
            val f = 240f - 50f * t / 0.3f
            phase += 2f * Math.PI.toFloat() * f / RATE
            out[i] = sin(phase) * (0.5f + 0.5f * sin(2f * Math.PI.toFloat() * 9f * t)) * exp(-t * 6f) * 0.3f +
                (rnd.nextFloat() * 2f - 1f) * 0.02f * exp(-t * 8f)
        }
        return out
    }

    /** Seamless 4 s ocean ambience loop: filtered noise with a periodic swell envelope. */
    fun ambienceLoop(): FloatArray {
        val n = RATE * 4
        val rnd = Random(21)
        val noise = FloatArray(n) { rnd.nextFloat() * 2f - 1f }
        // Crossfade the noise tail into its head so the 4 s loop has no seam click.
        val seam = (RATE * 0.2f).toInt()
        for (i in 0 until seam) {
            val u = i.toFloat() / seam
            noise[n - seam + i] = noise[n - seam + i] * (1f - u) + noise[i] * u
        }
        val filtered = lowpass(noise, 500f)
        val out = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toFloat() / RATE
            val swell = 0.55f + 0.45f * sin(2f * Math.PI.toFloat() * t / 4f - Math.PI.toFloat() / 2f)
            out[i] = filtered[i] * swell * 0.5f
        }
        return out
    }
}
