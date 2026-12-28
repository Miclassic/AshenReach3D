package com.ella.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/**
 * Event-driven game audio built from real recorded CC0 samples bundled in assets/sounds.
 * Playback is triggered by physics contacts on the exact frame they happen; volumes follow
 * camera proximity and the live wave phase, never a timer.
 */
class SoundEngine(context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(8)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()
    private val ids = mutableMapOf<String, Int>()
    private var ambienceStream = 0

    init {
        for (name in listOf("clang", "slap", "step", "creak", "ambience")) {
            val file = if (name == "slap") "splash" else if (name == "ambience") "ocean" else name
            ids[name] = try {
                context.assets.openFd("sounds/$file.wav").use { pool.load(it, 1) }
            } catch (_: Throwable) {
                0
            }
        }
    }

    fun play(name: String, volume: Float) {
        val id = ids[name] ?: return
        if (id == 0) return
        val v = volume.coerceIn(0f, 1f)
        if (v > 0.01f) pool.play(id, v, v, 1, 0, 1f)
    }

    fun startAmbience() {
        val id = ids["ambience"] ?: return
        if (id == 0) return
        if (ambienceStream == 0) ambienceStream = pool.play(id, 0f, 0f, 1, -1, 1f)
    }

    fun setAmbienceVolume(volume: Float) {
        if (ambienceStream != 0) {
            val v = volume.coerceIn(0f, 1f)
            pool.setVolume(ambienceStream, v, v)
        }
    }

    fun stopAmbience() {
        if (ambienceStream != 0) {
            pool.stop(ambienceStream)
            ambienceStream = 0
        }
    }

    fun release() {
        stopAmbience()
        pool.release()
    }
}
