package com.ashen.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProceduralKeyboardTest {
    @Test fun standardKeyboardHasSeparateKeycapsAndSpacebar() {
        val parts = ProceduralKeyboard.standardKeyboard()
        assertEquals(66, parts.size)
        assertEquals(1, parts.count { it.name == "Корпус клавиатуры" })
        assertEquals(64, parts.count { it.name.startsWith("Клавиша ") })
        assertEquals(1, parts.count { it.name == "Пробел" })
    }

    @Test fun everyKeyboardPartHasValidFiniteEditableGeometry() {
        val parts = ProceduralKeyboard.standardKeyboard()
        parts.forEach { part ->
            assertTrue(part.name + ": " + part.mesh.validate(), part.mesh.validate().isEmpty())
            assertTrue(part.mesh.positions.all { it.isFinite() })
            assertTrue(part.mesh.normals.all { it.isFinite() })
            assertTrue(part.mesh.normals.indices.step(3).all { i ->
                val nx = part.mesh.normals[i]
                val ny = part.mesh.normals[i + 1]
                val nz = part.mesh.normals[i + 2]
                nx * nx + ny * ny + nz * nz > 1e-8f
            })
            assertTrue(part.mesh.indices.all { it in 0 until part.mesh.vertexCount })
            assertTrue(listOf(part.x, part.y, part.z).all { it.isFinite() && it in -5f..5f })
            val quality = MeshQualityAnalyzer.inspect(part.mesh)
            assertEquals(part.name, 0, quality.degenerateTriangles)
            assertEquals(part.name, 0, quality.nonManifoldEdges)
        }
    }

    @Test fun keyboardFitsReasonableWorldBoundsAndKeysSitOnCase() {
        val parts = ProceduralKeyboard.standardKeyboard()
        val case = parts.single { it.name == "Корпус клавиатуры" }
        fun worldBounds(part: ProceduralKeyboard.Part): Pair<Float, Float> {
            val ys = part.mesh.positions.indices.step(3).map { part.mesh.positions[it + 1] + part.y }
            return ys.min() to ys.max()
        }
        val caseTop = worldBounds(case).second
        val keyParts = parts.filter { it.name.startsWith("Клавиша ") || it.name == "Пробел" }
        assertTrue(keyParts.all { worldBounds(it).first >= caseTop - 1e-4f })
        val allX = parts.flatMap { p -> p.mesh.positions.indices.step(3).map { p.mesh.positions[it] + p.x } }
        val allY = parts.flatMap { p -> p.mesh.positions.indices.step(3).map { p.mesh.positions[it + 1] + p.y } }
        val allZ = parts.flatMap { p -> p.mesh.positions.indices.step(3).map { p.mesh.positions[it + 2] + p.z } }
        assertTrue(allX.min() >= -5f && allX.max() <= 5f)
        assertTrue(allY.min() >= -5f && allY.max() <= 5f)
        assertTrue(allZ.min() >= -5f && allZ.max() <= 5f)
        assertTrue(allY.min() >= -0.581f)
        assertTrue(allY.max() < -0.50f)
    }
}
