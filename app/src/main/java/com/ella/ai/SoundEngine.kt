package com.ella.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File

/**
 * Event-driven game audio: presets are synthesised once into cache files and loaded into
 * a SoundPool. Volumes are set from camera proximity and physics state every frame, so
 * slaps, steps and clangs stay synchronised with the contacts that caused them.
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
        val presets = mapOf(
            "clang" to SoundPresets.metalClang(),
            "slap" to SoundPresets.waveSlap(),
            "step" to SoundPresets.footstepMetal(),
            "creak" to SoundPresets.ropeCreak(),
            "ambience" to SoundPresets.ambienceLoop()
        )
        for ((name, samples) in presets) {
            val file = File(context.cacheDir, "ella_sound_$name.wav")
            if (!file.exists() || file.length() != (44 + samples.size * 2).toLong()) {
                file.writeBytes(SoundPresets.wav(samples))
            }
            ids[name] = pool.load(file.absolutePath, 1)
        }
    }

    fun play(name: String, volume: Float) {
        val id = ids[name] ?: return
        val v = volume.coerceIn(0f, 1f)
        if (v > 0.01f) pool.play(id, v, v, 1, 0, 1f)
    }

    fun startAmbience() {
        val id = ids["ambience"] ?: return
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
