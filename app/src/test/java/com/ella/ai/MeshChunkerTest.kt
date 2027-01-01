package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshChunkerTest {
    @Test
    fun splitsByVertexAndIndexLimitsWithoutLosingTriangles() {
        val mesh = MeshData(
            name = "six vertices",
            positions = listOf(
                0f,0f,0f, 1f,0f,0f, 0f,1f,0f,
                2f,0f,0f, 3f,0f,0f, 2f,1f,0f
            ),
            indices = listOf(0,1,2, 3,4,5),
            normals = List(18) { if (it % 3 == 2) 1f else 0f },
            uvs = listOf(0f,0f, 1f,0f, 0f,1f, 0f,0f, 1f,0f, 0f,1f)
        )

        val chunks = MeshChunker.split(mesh, maxVertices = 3, maxIndices = 3)

        assertEquals(2, chunks.size)
        assertEquals(listOf(1, 1), chunks.map { it.triangleCount })
        assertEquals(listOf(3, 3), chunks.map { it.vertexCount })
        assertEquals(2, chunks.sumOf { it.triangleCount })
        assertTrue(chunks.all { it.validate().isEmpty() })
        assertTrue(chunks.all { it.normals.size == it.positions.size && it.uvs.size == it.vertexCount * 2 })
        assertEquals(listOf(0,1,2), chunks[0].indices)
        assertEquals(listOf(0,1,2), chunks[1].indices)
    }

    @Test
    fun keepsSharedVerticesWithinAChunkAndHonorsNativeCaps() {
        val mesh = MeshData(
            name = "shared",
            positions = listOf(0f,0f,0f, 1f,0f,0f, 0f,1f,0f, 1f,1f,0f),
            indices = listOf(0,1,2, 1,3,2)
        )
        val chunks = MeshChunker.split(mesh, maxVertices = 3, maxIndices = 3)
        assertEquals(2, chunks.size)
        assertTrue(chunks.all { it.vertexCount <= 3 && it.indices.size <= 3 })
        assertEquals(2, chunks.sumOf { it.triangleCount })
    }

    @Test
    fun validatesLargeNormalBuffersWithoutAllocatingPerVertexChunks() {
        val vertexCount = 40_000
        val positions = MutableList(vertexCount * 3) { 0f }
        positions[3] = 1f
        positions[7] = 1f
        val normals = MutableList(vertexCount * 3) { index -> if (index % 3 == 2) 1f else 0f }
        val mesh = MeshData(
            name = "large validation fixture",
            positions = positions,
            indices = listOf(0, 1, 2),
            normals = normals
        )
        assertTrue(mesh.validate().isEmpty())
    }

    @Test
    fun reportsDegenerateTrianglesAsOneBoundedDiagnostic() {
        val mesh = MeshData(
            name = "degenerate",
            positions = listOf(0f,0f,0f, 1f,0f,0f, 2f,0f,0f),
            indices = listOf(0,1,2, 0,1,2)
        )
        val errors = mesh.validate()
        assertEquals(1, errors.size)
        assertTrue(errors.single().contains("2 degenerate triangles"))
    }

    @Test
    fun returnsOriginalMeshWhenAlreadyWithinNativeLimits() {
        val mesh = MeshData(
            name = "small",
            positions = listOf(0f,0f,0f, 1f,0f,0f, 0f,1f,0f),
            indices = listOf(0,1,2)
        )
        assertTrue(MeshChunker.split(mesh).single() === mesh)
    }
}
