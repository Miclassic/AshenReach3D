package com.ella.ai

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class Hunyuan3dPartClientTest {
    private fun npy(values: LongArray): ByteArray {
        val raw = "{'descr': '<i8', 'fortran_order': False, 'shape': (" + values.size + ",), }"
        val padding = (16 - ((10 + raw.length + 1) % 16)) % 16
        val header = (raw + " ".repeat(padding) + "\n").toByteArray(Charsets.US_ASCII)
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x93.toByte(), 0x4e, 0x55, 0x4d, 0x50, 0x59, 1, 0))
        out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(header.size.toShort()).array())
        out.write(header)
        values.forEach { out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(it).array()) }
        return out.toByteArray()
    }

    private fun twoTriangleGlb(): ByteArray {
        val binary = ByteBuffer.allocate(72).order(ByteOrder.LITTLE_ENDIAN).apply {
            val vertices = listOf(
                0f,0f,0f, 1f,0f,0f, 0f,1f,0f,
                2f,0f,0f, 3f,0f,0f, 2f,1f,0f
            )
            vertices.forEach { putFloat(it) }
        }.array()
        val json = """{"asset":{"version":"2.0"},"buffers":[{"byteLength":72}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":72}],"accessors":[{"bufferView":0,"componentType":5126,"count":6,"type":"VEC3"}],"meshes":[{"name":"Two surfaces","primitives":[{"attributes":{"POSITION":0}}]}],"nodes":[{"mesh":0}],"scenes":[{"nodes":[0]}],"scene":0}"""
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val jsonLength = (jsonBytes.size + 3) and -4
        val out = ByteArrayOutputStream()
        fun intLE(value: Int) { out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()) }
        intLE(0x46546C67); intLE(2); intLE(12 + 8 + jsonLength + 8 + binary.size)
        intLE(jsonLength); intLE(0x4E4F534A); out.write(jsonBytes)
        repeat(jsonLength - jsonBytes.size) { out.write(0x20) }
        intLE(binary.size); intLE(0x004E4942); out.write(binary)
        return out.toByteArray()
    }

    @Test fun parsesInt64FaceLabelsIncludingUnassignedFaces() {
        assertArrayEquals(intArrayOf(0, 4, -1, 4), Hunyuan3dPartClient.parseNpyFaceIds(npy(longArrayOf(0, 4, -1, 4))))
    }

    @Test fun rejectsNonNpyAndOutOfRangeIds() {
        assertThrows(IllegalArgumentException::class.java) {
            Hunyuan3dPartClient.parseNpyFaceIds(ByteArray(32))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Hunyuan3dPartClient.parseNpyFaceIds(npy(longArrayOf(Int.MAX_VALUE.toLong() + 1)))
        }
    }

    @Test fun splitsOriginalTrianglesIntoIndependentlyEditableSegments() {
        val source = GlbImporter.read(twoTriangleGlb())
        val result = MeshSemanticSegmenter.split(source, intArrayOf(7, 9))
        assertEquals(2, result.size)
        assertEquals(listOf(7, 9), result.map { it.id })
        assertEquals(listOf(1, 1), result.map { it.triangleCount })
        assertEquals(3, result[0].mesh.vertexCount)
        assertEquals(3, result[1].mesh.vertexCount)
        assertTrue(result.all { it.mesh.validate().isEmpty() })
    }

    @Test fun rejectsFaceOrderOrCountMismatchInsteadOfCreatingBrokenParts() {
        val source = GlbImporter.read(twoTriangleGlb())
        assertThrows(IllegalArgumentException::class.java) {
            MeshSemanticSegmenter.split(source, intArrayOf(1))
        }
    }
}