package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshComponentSplitterTest {
    @Test fun splitsDisconnectedTrianglesIntoIndependentMeshes() {
        val mesh = MeshData(
            name = "Two islands",
            positions = listOf(
                0f,0f,0f, 1f,0f,0f, 0f,1f,0f,
                4f,0f,0f, 5f,0f,0f, 4f,1f,0f
            ),
            indices = listOf(0,1,2, 3,4,5),
            normals = List(6) { listOf(0f,0f,1f) }.flatten(),
            uvs = listOf(0f,0f, 1f,0f, 0f,1f, 0f,0f, 1f,0f, 0f,1f)
        )
        val parts = MeshComponentSplitter.split(mesh)
        assertEquals(2, parts.size)
        assertEquals(3, parts[0].vertexCount)
        assertEquals(1, parts[0].triangleCount)
        assertEquals(3, parts[1].vertexCount)
        assertEquals(1, parts[1].triangleCount)
        assertEquals(9, parts[0].normals.size)
        assertEquals(6, parts[0].uvs.size)
        assertTrue(parts.all { it.validate().isEmpty() })
    }

    @Test fun keepsConnectedMeshAsOneEditablePart() {
        val mesh = MeshData(
            name = "Connected quad",
            positions = listOf(0f,0f,0f, 1f,0f,0f, 1f,1f,0f, 0f,1f,0f),
            indices = listOf(0,1,2, 0,2,3)
        )
        val parts = MeshComponentSplitter.split(mesh)
        assertEquals(1, parts.size)
        assertEquals(2, parts.single().triangleCount)
    }
}
