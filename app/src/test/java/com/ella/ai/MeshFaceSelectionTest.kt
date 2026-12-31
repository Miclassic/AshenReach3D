package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshFaceSelectionTest {
    @Test fun extractsSelectedFacesAndPreservesAttributes() {
        val mesh = MeshData(
            name = "Sculpt",
            positions = listOf(
                0f,0f,0f, 1f,0f,0f, 0f,1f,0f, 1f,1f,0f
            ),
            indices = listOf(0,1,2, 1,3,2),
            normals = List(4) { listOf(0f,0f,1f) }.flatten(),
            uvs = listOf(0f,0f, 1f,0f, 0f,1f, 1f,1f),
            triangleMaterialSlots = listOf(2,4)
        )
        val result = MeshFaceSelection.extract(mesh, setOf(1))
        assertEquals(1, result.selected.triangleCount)
        assertEquals(listOf(4), result.selected.triangleMaterialSlots)
        assertEquals(1, result.remaining?.triangleCount)
        assertEquals(listOf(2), result.remaining?.triangleMaterialSlots)
        assertEquals(9, result.selected.normals.size)
        assertEquals(6, result.selected.uvs.size)
        assertTrue(result.selected.validate(materialCount = 5).isEmpty())
        assertNotNull(result.remaining)
    }

    @Test fun selectingEveryFaceReturnsNoRemainder() {
        val mesh = MeshData(
            name = "Single face",
            positions = listOf(0f,0f,0f, 1f,0f,0f, 0f,1f,0f),
            indices = listOf(0,1,2)
        )
        val result = MeshFaceSelection.extract(mesh, setOf(0))
        assertEquals(1, result.selected.triangleCount)
        assertNull(result.remaining)
    }
}
