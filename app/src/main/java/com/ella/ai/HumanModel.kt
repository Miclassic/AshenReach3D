package com.ella.ai

import android.content.Context
import android.graphics.BitmapFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Loads the baked proportioned human mesh (mid-stride walk pose, Mixamo Soldier via three.js
 * examples, royalty-free) and its 128x128 texture from assets. The engine has no runtime
 * skinning, so the pose is baked offline; life is added by procedural bob and lean.
 */
object HumanModel {
    fun mesh(context: Context): MeshData {
        fun floats(name: String): FloatArray {
            val bytes = context.assets.open("model/$name").use { it.readBytes() }
            val out = FloatArray(bytes.size / 4)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(out)
            return out
        }
        val positions = floats("human_pos.f32")
        val normals = floats("human_nrm.f32")
        val uvs = floats("human_uv.f32")
        val indexBytes = context.assets.open("model/human_idx.u16").use { it.readBytes() }
        val buffer = ByteBuffer.wrap(indexBytes).order(ByteOrder.LITTLE_ENDIAN)
        val indices = IntArray(indexBytes.size / 2) { buffer.short.toInt() and 0xffff }
        return MeshData(
            name = "Игрок",
            positions = positions.toList(),
            indices = indices.toList(),
            normals = normals.toList(),
            uvs = uvs.toList()
        )
    }

    fun texture(context: Context): ByteArray {
        val bitmap = BitmapFactory.decodeStream(context.assets.open("model/human_128.png"))
        val pixels = IntArray(128 * 128)
        bitmap.getPixels(pixels, 0, 128, 0, 0, 128, 128)
        val out = ByteArray(128 * 128 * 4)
        for (i in pixels.indices) {
            out[i * 4] = (pixels[i] shr 16 and 0xff).toByte()
            out[i * 4 + 1] = (pixels[i] shr 8 and 0xff).toByte()
            out[i * 4 + 2] = (pixels[i] and 0xff).toByte()
            out[i * 4 + 3] = (pixels[i] shr 24 and 0xff).toByte()
        }
        return out
    }
}
