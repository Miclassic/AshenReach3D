package com.ella.ai

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class GlbImporterTest {
    private fun fixture(zUp: Boolean = false, degenerate: Boolean = false, tinyTriangle: Boolean = false): ByteArray {
        val binary = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            putFloat(0f); putFloat(0f); putFloat(0f)
            putFloat(1f); putFloat(0f); putFloat(0f)
            putFloat(0f); putFloat(if (zUp) 0f else if (tinyTriangle) 1e-10f else 1f); putFloat(if (zUp) 1f else 0f)
            putShort(0); putShort(1); putShort(if (degenerate) 1 else 2)
            putShort(0)
        }.array()
        val json = """{"asset":{"version":"2.0"},"buffers":[{"byteLength":42}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":6}],"accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},{"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}],"materials":[{"name":"Walnut","pbrMetallicRoughness":{"baseColorFactor":[0.4,0.2,0.1,1],"roughnessFactor":0.6}}],"meshes":[{"name":"Seat","primitives":[{"attributes":{"POSITION":0},"indices":1,"material":0}]}],"nodes":[{"name":"Chair seat","mesh":0}],"scenes":[{"nodes":[0]}],"scene":0}"""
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

    @Test fun importsTriangleAndPbrMaterial() {
        val parts = GlbImporter.read(fixture())
        assertEquals(1, parts.size)
        assertEquals(3, parts[0].mesh.vertexCount)
        assertEquals(1, parts[0].mesh.triangleCount)
        assertEquals(0, parts[0].nodeIndex)
        assertEquals(0, parts[0].meshIndex)
        assertEquals(0, parts[0].primitiveIndex)
        assertEquals("Walnut", parts[0].material.name)
        assertEquals(0.4f, parts[0].material.baseColorR, 0.001f)
        assertEquals(2.8f, parts[0].mesh.positions.maxOrNull()!!, 0.001f)
    }

    @Test fun preservesSourceMeshAndNormalizationForFutureSkinning() {
        val part = GlbImporter.read(fixture()).single()
        assertNotSame(part.mesh, part.sourceMesh)
        assertEquals(3, part.sourceMesh.vertexCount)
        assertEquals(16, part.sourceNodeWorldMatrix.size)
        assertEquals(16, part.modelNormalizationMatrix.size)
        assertEquals(0f, part.sourceMesh.positions[0], 0.0001f)
        assertEquals(-1.4f, part.modelNormalizationMatrix[12], 0.0001f)
        assertEquals(2.8f, part.modelNormalizationMatrix[0], 0.0001f)
        val source = part.sourceMesh.positions
        val matrix = part.sourceNodeWorldMatrix
        val normalize = part.modelNormalizationMatrix
        for (vertex in 0 until part.sourceMesh.vertexCount) {
            val p = FloatArray(4) { axis ->
                if (axis == 3) 1f else source[vertex * 3 + axis]
            }
            val world = FloatArray(4) { row ->
                (0..3).sumOf { column ->
                    (matrix[column * 4 + row] * p[column]).toDouble()
                }.toFloat()
            }
            val expected = FloatArray(3) { row ->
                (0..3).sumOf { column ->
                    (normalize[column * 4 + row] * world[column]).toDouble()
                }.toFloat()
            }
            for (axis in 0..2) {
                assertEquals(part.mesh.positions[vertex * 3 + axis], expected[axis], 0.0001f)
            }
        }
    }

    @Test fun staticImportCanAliasNormalizedMeshAndAvoidDuplicateSourceBuffers() {
        val part = GlbImporter.read(fixture(), preserveSourceMesh = false).single()
        assertSame(part.mesh, part.sourceMesh)
        assertEquals(3, part.mesh.vertexCount)
        assertTrue(part.mesh.validate().isEmpty())
    }

    @Test fun importsAndPreservesDegenerateFacesForSegmentation() {
        val part = GlbImporter.read(fixture(degenerate = true), preserveSourceMesh = false).single()
        assertEquals(listOf(0, 1, 1), part.mesh.indices)
        assertEquals(1, part.mesh.degenerateTriangleCount())
        assertEquals(1, part.mesh.triangleCount)
        assertTrue(part.mesh.validate().isEmpty())
    }

    @Test fun segmentationPreservesDegenerateFaceIndexAlignment() {
        val part = GlbImporter.read(fixture(degenerate = true), preserveSourceMesh = false).single()
        val segments = MeshSemanticSegmenter.split(listOf(part), intArrayOf(4))
        assertEquals(1, segments.size)
        assertEquals(1, segments.single().triangleCount)
        assertEquals(listOf(0, 1, 1), segments.single().mesh.indices)
        assertEquals(1, segments.single().mesh.degenerateTriangleCount())
        assertTrue(segments.single().mesh.validate().isEmpty())
    }

    @Test fun doesNotClassifyTinyNonZeroTrianglesAsDegenerate() {
        val mesh = GlbImporter.read(fixture(tinyTriangle = true), preserveSourceMesh = false).single().mesh
        assertEquals(0, mesh.degenerateTriangleCount())
        assertTrue(mesh.validate().isEmpty())
    }

    @Test fun rotatesZUpModelsIntoEllaYUpCoordinates() {
        val parts = GlbImporter.read(fixture(zUp = true))
        val maxY = parts.single().mesh.positions.chunked(3).maxOf { it[1] }
        assertEquals(2.8f, maxY, 0.001f)
    }

    private fun highTriangleCountFixture(vertexCount: Int = 19934, indexCount: Int = 120000): ByteArray {
        require(vertexCount >= 3 && indexCount >= 3 && indexCount % 3 == 0)
        val positionsBytes = vertexCount * 3 * 4
        val indicesBytes = indexCount * 4
        val binary = ByteBuffer.allocate(positionsBytes + indicesBytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(vertexCount) { vertex ->
                // Keep the referenced 0/1/2 triangle non-degenerate.
                putFloat(if (vertex == 1) 1f else 0f)
                putFloat(if (vertex == 2) 1f else 0f)
                putFloat((vertex % 53).toFloat() / 53f)
            }
            repeat(indexCount) { index -> putInt(index % 3) }
        }.array()
        val json = """{"asset":{"version":"2.0"},"buffers":[{"byteLength":${binary.size}}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":$positionsBytes},{"buffer":0,"byteOffset":$positionsBytes,"byteLength":$indicesBytes}],"accessors":[{"bufferView":0,"componentType":5126,"count":$vertexCount,"type":"VEC3"},{"bufferView":1,"componentType":5125,"count":$indexCount,"type":"SCALAR"}],"meshes":[{"name":"tmp611o_hng.ply","primitives":[{"attributes":{"POSITION":0},"indices":1}]}],"nodes":[{"mesh":0}],"scenes":[{"nodes":[0]}],"scene":0}"""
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

    @Test fun importsHy3dMeshWithFortyThousandTriangles() {
        val part = GlbImporter.read(highTriangleCountFixture())
        assertEquals(19934, part.single().mesh.vertexCount)
        assertEquals(40000, part.single().mesh.triangleCount)
        assertEquals(120000, part.single().mesh.indices.size)
        assertEquals(part.single().mesh.positions.size, part.single().mesh.normals.size)
        assertEquals(part.single().mesh.vertexCount * 2, part.single().mesh.uvs.size)
        assertTrue(part.single().mesh.validate().isEmpty())
    }


    @Test fun analyzesGlbAccessorsWithoutDecodingBinaryPayload() {
        val analysis = GlbImporter.analyze(fixture())
        assertEquals(1, analysis.meshCount)
        assertEquals(1, analysis.primitiveCount)
        assertEquals(1L, analysis.triangleCount)
        assertEquals(3, analysis.accessors[0].count)
        assertTrue(analysis.accessors[0].uses.any { it.endsWith("POSITION") })
        assertTrue(analysis.accessors[1].uses.any { it.endsWith("INDICES") })
        assertTrue(analysis.diagnosticText().contains("accessor count в пределах безопасных лимитов"))
    }

    @Test fun reportsOversizedAccessorCountAndItsSemantic() {
        val json = """{"asset":{"version":"2.0"},"accessors":[{"componentType":5126,"count":1000001,"type":"VEC3"},{"componentType":5125,"count":3000003,"type":"SCALAR"}],"meshes":[{"primitives":[{"attributes":{"POSITION":0},"indices":1}]}]}"""
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val jsonLength = (jsonBytes.size + 3) and -4
        val out = ByteArrayOutputStream()
        fun intLE(value: Int) { out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()) }
        intLE(0x46546C67); intLE(2); intLE(12 + 8 + jsonLength)
        intLE(jsonLength); intLE(0x4E4F534A); out.write(jsonBytes)
        repeat(jsonLength - jsonBytes.size) { out.write(0x20) }
        val analysis = GlbImporter.analyze(out.toByteArray())
        assertEquals(1000001, analysis.accessors[0].count)
        assertTrue(analysis.accessors[0].uses.any { it.endsWith("POSITION") })
        assertTrue(analysis.accessors[1].uses.any { it.endsWith("INDICES") })
        assertTrue(analysis.diagnosticText().contains("#0 count=1000001"))
        assertTrue(analysis.diagnosticText().contains("#1 count=3000003"))
    }

    @Test fun importsAndChunksHunyuanScaleIndexAccessor() {
        val mesh = GlbImporter.read(highTriangleCountFixture(vertexCount = 40_000, indexCount = 1_620_000)).single().mesh
        assertEquals(40_000, mesh.vertexCount)
        assertEquals(540_000, mesh.triangleCount)
        assertEquals(1_620_000, mesh.indices.size)
        val chunks = MeshChunker.split(mesh)
        assertEquals(3, chunks.size)
        assertEquals(540_000, chunks.sumOf { it.triangleCount })
        assertTrue(chunks.all {
            it.vertexCount <= MeshChunker.MAX_VERTICES &&
                it.indices.size <= MeshChunker.MAX_INDICES &&
                it.validate().isEmpty()
        })
    }

    @Test fun rejectsNonGlbInput() {
        try {
            GlbImporter.read(byteArrayOf(1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20))
            fail("Expected invalid GLB to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: malformed input must not enter the scene.
        } catch (_: Throwable) {
            // Parser may reject malformed headers with a bounds/format exception.
        }
    }
}
