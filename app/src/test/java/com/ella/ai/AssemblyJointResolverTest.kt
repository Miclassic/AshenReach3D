package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class AssemblyJointResolverTest {
    private fun box(name: String, assembly: String, x: Double, y: Double, z: Double,
                    width: Double, height: Double, depth: Double) =
        JSONObject().put("type", "procedural_mesh").put("shape", "box")
            .put("name", name).put("assembly_id", assembly)
            .put("x", x).put("y", y).put("z", z)
            .put("width", width).put("height", height).put("depth", depth)

    @Test fun closesTangentJointWithSmallControlledOverlap() {
        val actions = JSONArray()
            .put(box("seat", "chair", 0.0, 0.0, 0.0, 1.0, 0.12, 0.8))
            .put(box("back", "chair", 0.0, 0.18, -0.34, 1.0, 0.24, 0.12))
        val meshes = mapOf(
            0 to ProceduralMeshFactory.fromAction(actions.getJSONObject(0)),
            1 to ProceduralMeshFactory.fromAction(actions.getJSONObject(1))
        )
        val before = actions.getJSONObject(1).getDouble("y")
        val fixes = AssemblyJointResolver.resolve(actions, meshes)
        assertTrue("expected a detected seat/back joint", fixes > 0)
        assertTrue(actions.getJSONObject(1).getDouble("y") < before)
        assertTrue(abs(actions.getJSONObject(1).getDouble("y") - before) <= 0.035)
    }

    @Test fun closesTwoAxisEdgeJointForChairBackAndSeat() {
        val actions = JSONArray()
            .put(box("seat", "chair", 0.0, 0.475, 0.0, 0.5, 0.05, 0.5))
            .put(box("back", "chair", 0.0, 0.8, 0.275, 0.5, 0.6, 0.05))
        val meshes = mapOf(
            0 to ProceduralMeshFactory.fromAction(actions.getJSONObject(0)),
            1 to ProceduralMeshFactory.fromAction(actions.getJSONObject(1))
        )
        val beforeY = actions.getJSONObject(1).getDouble("y")
        val beforeZ = actions.getJSONObject(1).getDouble("z")
        val fixes = AssemblyJointResolver.resolve(actions, meshes)
        assertTrue("expected a detected two-axis edge joint", fixes >= 2)
        assertTrue("backrest should overlap the seat vertically", actions.getJSONObject(1).getDouble("y") < beforeY)
        assertTrue("backrest should overlap the seat in depth", actions.getJSONObject(1).getDouble("z") < beforeZ)
        assertTrue(abs(actions.getJSONObject(1).getDouble("y") - beforeY) <= 0.035)
        assertTrue(abs(actions.getJSONObject(1).getDouble("z") - beforeZ) <= 0.035)
    }

    @Test fun doesNotMovePartsFromDifferentAssemblies() {
        val actions = JSONArray()
            .put(box("part-a", "assembly-a", 0.0, 0.0, 0.0, 1.0, 0.1, 0.5))
            .put(box("part-b", "assembly-b", 0.0, 0.1, 0.0, 1.0, 0.1, 0.5))
        val meshes = mapOf(
            0 to ProceduralMeshFactory.fromAction(actions.getJSONObject(0)),
            1 to ProceduralMeshFactory.fromAction(actions.getJSONObject(1))
        )
        assertEquals(0, AssemblyJointResolver.resolve(actions, meshes))
        assertEquals(0.1, actions.getJSONObject(1).getDouble("y"), 1e-6)
    }

    @Test fun doesNotPullPartsAcrossLargeGaps() {
        val actions = JSONArray()
            .put(box("base", "same", 0.0, 0.0, 0.0, 1.0, 0.1, 0.5))
            .put(box("remote", "same", 0.0, 0.5, 0.0, 1.0, 0.1, 0.5))
        val meshes = mapOf(
            0 to ProceduralMeshFactory.fromAction(actions.getJSONObject(0)),
            1 to ProceduralMeshFactory.fromAction(actions.getJSONObject(1))
        )
        assertEquals(0, AssemblyJointResolver.resolve(actions, meshes))
        assertEquals(0.5, actions.getJSONObject(1).getDouble("y"), 1e-6)
    }
}
