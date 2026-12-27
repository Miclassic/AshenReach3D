package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-Kotlin tests (no org.json) so they pass both on the JVM harness and Android unit tests. */
class ParametricLayoutTest {
    private fun spec() = ParametricLayout.Spec(
        assembly = "kb", rows = 3, cols = 8,
        baseMaterial = "black", cellMaterial = "gold",
        spacebarWidth = 0.10f
    )

    @Test
    fun expandsToBasePlusGridPlusSpacebar() {
        val parts = ParametricLayout.parts(spec())
        assertEquals(1 + 24 + 1, parts.size)
        assertTrue(parts.all { it.assembly == "kb" })
    }

    @Test
    fun keycapsSitAboveBaseTopNotBuriedOrFlush() {
        val parts = ParametricLayout.parts(spec())
        val base = parts.first()
        val baseTop = base.y + base.height / 2
        for (p in parts.drop(1)) {
            assertTrue("part ${p.name} must sit above base top", p.y - p.height / 2 >= baseTop - 1e-6f)
        }
    }

    @Test
    fun gridIsCenteredAndSpacedWithoutOverlap() {
        val parts = ParametricLayout.parts(spec())
        val cells = parts.drop(1).dropLast(1)
        val xs = cells.map { it.x }.sorted()
        assertTrue("grid centered", kotlin.math.abs(xs.first() + xs.last()) < 1e-6f)
        val distinct = xs.distinct()
        val step = 0.018f + 0.006f
        for (i in 1 until distinct.size) {
            assertEquals(step, distinct[i] - distinct[i - 1], 1e-6f)
        }
    }

    @Test
    fun spacebarWiderAndInFrontOfGrid() {
        val parts = ParametricLayout.parts(spec())
        val space = parts.last()
        assertEquals("spacebar", space.name)
        assertTrue(space.width > 0.018f)
        val cells = parts.drop(1).dropLast(1)
        assertTrue(space.z > cells.maxOf { it.z })
    }

    @Test
    fun materialSynonymsNormalized() {
        assertEquals("cream", MaterialPalette.normalize("beige"))
        assertEquals("gold", MaterialPalette.normalize("golden"))
        assertEquals("metal", MaterialPalette.normalize("metallic"))
        assertEquals("wood", MaterialPalette.normalize("wooden"))
    }

    @Test
    fun generatedMeshesPassValidation() {
        for (p in ParametricLayout.parts(spec())) {
            val mesh = ProceduralMeshFactory.roundedBox(p.name, p.width, p.height, p.depth, p.bevel, p.segments)
            assertTrue("part ${p.name} validates", mesh.validate().isEmpty())
        }
    }
}
