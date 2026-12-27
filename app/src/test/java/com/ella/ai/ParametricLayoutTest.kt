package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParametricLayoutTest {
    private fun keyboardLayout(): JSONObject = JSONObject()
        .put("type", "parametric_layout")
        .put("assembly_id", "kb")
        .put("base", JSONObject().put("shape", "rounded_box")
            .put("width", 0.44).put("height", 0.03).put("depth", 0.15).put("material", "black"))
        .put("grid", JSONObject().put("rows", 3).put("cols", 8)
            .put("cell_width", 0.018).put("cell_height", 0.012).put("cell_depth", 0.018)
            .put("gap_x", 0.006).put("gap_z", 0.006).put("material", "gold")
            .put("shape", "beveled_box").put("segments", 1))
        .put("elevation", 0.002)
        .put("spacebar", JSONObject().put("width", 0.10))

    @Test
    fun expandsToBasePlusGridPlusSpacebar() {
        val parts = ParametricLayout.expandOne(keyboardLayout())
        // 1 base + 3*8 cells + 1 spacebar
        assertEquals(1 + 24 + 1, parts.length())
        assertTrue((0 until parts.length()).all { parts.getJSONObject(it).optString("type") == "procedural_mesh" })
        assertTrue((0 until parts.length()).all { parts.getJSONObject(it).optString("assembly_id") == "kb" })
    }

    @Test
    fun keycapsSitAboveBaseTopNotBuriedOrFlush() {
        val parts = ParametricLayout.expandOne(keyboardLayout())
        val base = parts.getJSONObject(0)
        val baseTop = base.optDouble("y") + base.optDouble("height") / 2
        for (i in 1 until parts.length()) {
            val cell = parts.getJSONObject(i)
            val cellBottom = cell.optDouble("y") - cell.optDouble("height") / 2
            assertTrue("part $i must sit above base top", cellBottom >= baseTop - 1e-6)
        }
    }

    @Test
    fun gridIsCenteredAndSpacedWithoutOverlap() {
        val parts = ParametricLayout.expandOne(keyboardLayout())
        val cells = (1 until parts.length() - 1).map { parts.getJSONObject(it) }
        val xs = cells.map { it.optDouble("x") }.sorted()
        val minX = xs.first(); val maxX = xs.last()
        assertTrue("grid centered", kotlin.math.abs(minX + maxX) < 1e-6)
        // adjacent columns separated by cell_width + gap_x
        val step = 0.018 + 0.006
        val distinctX = xs.distinct()
        for (i in 1 until distinctX.size) {
            assertEquals(step, distinctX[i] - distinctX[i - 1], 1e-6)
        }
    }

    @Test
    fun materialSynonymsNormalizedAndNoHandComputedCoordsNeeded() {
        val layout = keyboardLayout()
        layout.getJSONObject("base").put("material", "beige")
        layout.getJSONObject("grid").put("material", "golden")
        val parts = ParametricLayout.expandOne(layout)
        assertEquals("cream", parts.getJSONObject(0).optString("material"))
        assertEquals("gold", parts.getJSONObject(1).optString("material"))
    }

    @Test
    fun expandReplacesParametricActionInPlace() {
        val actions = JSONArray().put(keyboardLayout())
            .put(JSONObject().put("type", "set_camera").put("zoom", 2.0))
        ParametricLayout.expand(actions)
        assertTrue((0 until actions.length()).none { actions.getJSONObject(it).optString("type") == "parametric_layout" })
        assertEquals(1 + 24 + 1 + 1, actions.length())
        assertEquals("set_camera", actions.getJSONObject(actions.length() - 1).optString("type"))
    }

    @Test
    fun generatedMeshesPassValidation() {
        val parts = ParametricLayout.expandOne(keyboardLayout())
        for (i in 0 until parts.length()) {
            val mesh = ProceduralMeshFactory.fromAction(parts.getJSONObject(i))
            assertTrue("part $i validates", mesh.validate().isEmpty())
        }
    }
}
