package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChairAssemblyCompleterTest {
    private fun part(name: String, x: Double, y: Double, z: Double,
                     width: Double, height: Double, depth: Double) =
        JSONObject().put("type", "procedural_mesh").put("shape", "box")
            .put("name", name).put("assembly_id", "chair_001")
            .put("x", x).put("y", y).put("z", z)
            .put("width", width).put("height", height).put("depth", depth)

    private fun incompleteChair(): JSONArray = JSONArray()
        .put(part("Seat", 0.0, 0.475, 0.0, 0.5, 0.05, 0.5))
        .put(part("FrontLeftLeg", -0.225, 0.225, -0.225, 0.05, 0.45, 0.05))
        .put(part("FrontRightLeg", 0.225, 0.225, -0.225, 0.05, 0.45, 0.05))
        .put(part("BackLeftLeg", -0.225, 0.225, 0.225, 0.05, 0.45, 0.05))
        .put(part("BackRightLeg", 0.225, 0.225, 0.225, 0.05, 0.45, 0.05))
        .put(part("Backrest", 0.0, 0.8, 0.275, 0.5, 0.6, 0.05))
        .put(part("FrontRail", 0.0, 0.225, -0.225, 0.5, 0.03, 0.05))
        .put(part("BackRail", 0.0, 0.225, 0.225, 0.5, 0.03, 0.05))

    @Test fun addsTwoIndependentSideRailsToIncompleteChair() {
        val actions = incompleteChair()
        val result = ChairAssemblyCompleter.complete(actions)
        assertEquals(2, result.addedParts)
        assertEquals(1, result.completedAssemblies)
        val added = (8 until actions.length()).map { actions.getJSONObject(it) }
        assertEquals(setOf("SideRailLeft", "SideRailRight"), added.map { it.getString("name") }.toSet())
        added.forEach {
            assertEquals("chair_001", it.getString("assembly_id"))
            assertEquals("procedural_mesh", it.getString("type"))
            assertTrue(it.getDouble("depth") >= 0.45)
            assertEquals(0.03, it.getDouble("height"), 1e-6)
            assertEquals(0.225, it.getDouble("y"), 1e-6)
        }
    }

    @Test fun isIdempotentAndDoesNotDuplicateRails() {
        val actions = incompleteChair()
        assertEquals(2, ChairAssemblyCompleter.complete(actions).addedParts)
        assertEquals(0, ChairAssemblyCompleter.complete(actions).addedParts)
        assertEquals(10, actions.length())
    }

    @Test fun ignoresAssembliesWithoutFullChairStructure() {
        val actions = incompleteChair()
        actions.remove(7)
        assertEquals(0, ChairAssemblyCompleter.complete(actions).addedParts)
        assertEquals(7, actions.length())
    }

    @Test fun ignoresNonChairAssemblies() {
        val actions = JSONArray()
        val table = part("TableTop", 0.0, 0.5, 0.0, 1.0, 0.1, 1.0)
        table.put("assembly_id", "table_001")
        actions.put(table)
        assertEquals(0, ChairAssemblyCompleter.complete(actions).addedParts)
        assertEquals(1, actions.length())
    }
}
