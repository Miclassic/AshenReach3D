package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CharacterProportionResolverTest {
    private fun profile(headToBody: Double = 6.0, handScale: Double = 1.25) = JSONObject()
        .put("profile_id", "ella.painterly").put("version", "0.2.0")
        .put("units", JSONObject().put("length", "m").put("up", "+Y").put("color_space", "linear_srgb"))
        .put("core", JSONObject())
        .put("categories", JSONObject().put("character",
            JSONObject().put("head_to_body", headToBody).put("hand_scale", handScale)))
        .put("seed", 730142)

    private fun part(name: String, role: String, y: Double, height: Double, profile: JSONObject? = null) =
        JSONObject().put("type", "procedural_mesh").put("shape", "ellipsoid")
            .put("name", name).put("semantic_role", role).put("assembly_id", "character-a")
            .put("x", 0.0).put("y", y).put("z", 0.0)
            .put("radius_x", 0.15).put("radius_y", height / 2.0).put("radius_z", 0.12)
            .put("segments", 16).put("rings", 8)
            .apply {
                if (profile != null) put("art_direction",
                    JSONObject().put("category", "character").put("profile", profile))
            }

    @Test fun headHeightIsDerivedFromBodySpanAndRequestedRatio() {
        val actions = JSONArray()
            .put(part("torso", "torso", 1.0, 1.0, profile()))
            .put(part("legs", "legs", 0.25, 0.5))
            .put(part("head", "head", 1.8, 0.5))
        val meshes = (0 until actions.length()).associateWith {
            ProceduralMeshFactory.fromAction(actions.getJSONObject(it))
        }.toMutableMap()
        val before = MeshQualityAnalyzer.inspect(meshes.getValue(2)).boundsMax[1] -
            MeshQualityAnalyzer.inspect(meshes.getValue(2)).boundsMin[1]
        val report = CharacterProportionResolver.resolve(actions, meshes)
        val after = MeshQualityAnalyzer.inspect(meshes.getValue(2)).boundsMax[1] -
            MeshQualityAnalyzer.inspect(meshes.getValue(2)).boundsMin[1]
        val bodyHeight = 1.5f
        assertEquals(1, report.adjustedHeads)
        assertTrue(after < before)
        assertEquals(6.0f, (bodyHeight + after) / after, 0.02f)
    }

    @Test fun headRatioIgnoresClothingAndAccessories() {
        val actions = JSONArray()
            .put(part("torso", "torso", 1.0, 1.0, profile()))
            .put(part("legs", "legs", 0.25, 0.5))
            .put(part("hat", "hat", 2.0, 0.8))
            .put(part("head", "head", 1.8, 0.5))
        val meshes = (0 until actions.length()).associateWith {
            ProceduralMeshFactory.fromAction(actions.getJSONObject(it))
        }.toMutableMap()
        CharacterProportionResolver.resolve(actions, meshes)
        val head = MeshQualityAnalyzer.inspect(meshes.getValue(3))
        val headHeight = head.boundsMax[1] - head.boundsMin[1]
        assertEquals(6.0f, (1.5f + headHeight) / headHeight, 0.02f)
    }

    @Test fun handScaleChangesOnlyExplicitHandParts() {
        val actions = JSONArray()
            .put(part("torso", "torso", 1.0, 1.0, profile()))
            .put(part("left hand", "left_hand", 0.3, 0.2))
            .put(part("right hand", "right_hand", 0.3, 0.2))
        val meshes = (0 until actions.length()).associateWith {
            ProceduralMeshFactory.fromAction(actions.getJSONObject(it))
        }.toMutableMap()
        val torsoBefore = meshes.getValue(0).positions
        val handBefore = meshes.getValue(1).positions
        val report = CharacterProportionResolver.resolve(actions, meshes)
        assertEquals(2, report.adjustedHands)
        assertEquals(torsoBefore, meshes.getValue(0).positions)
        assertNotEquals(handBefore, meshes.getValue(1).positions)
        assertEquals(handBefore.size, meshes.getValue(1).positions.size)
        assertEquals(0, MeshQualityAnalyzer.inspect(meshes.getValue(1)).degenerateTriangles)
    }

    @Test fun ignoresPropsAndAssembliesWithoutCharacterProfile() {
        val actions = JSONArray().put(JSONObject().put("type", "procedural_mesh").put("shape", "box")
            .put("assembly_id", "table").put("semantic_role", "head")
            .put("width", 1).put("height", 1).put("depth", 1))
        val meshes = mutableMapOf(0 to ProceduralMeshFactory.fromAction(actions.getJSONObject(0)))
        val before = meshes.getValue(0).positions
        val report = CharacterProportionResolver.resolve(actions, meshes)
        assertFalse(report.changed)
        assertEquals(before, meshes.getValue(0).positions)
    }

    @Test fun isDeterministicForIdenticalActions() {
        fun build(): Pair<CharacterProportionResolver.Report, List<Float>> {
            val actions = JSONArray().put(part("torso", "torso", 1.0, 1.0, profile()))
                .put(part("head", "head", 1.8, 0.5)).put(part("hand", "hand", 0.2, 0.2))
            val meshes = (0 until actions.length()).associateWith {
                ProceduralMeshFactory.fromAction(actions.getJSONObject(it))
            }.toMutableMap()
            val report = CharacterProportionResolver.resolve(actions, meshes)
            return report to meshes.toSortedMap().values.flatMap { it.positions }
        }
        val first = build(); val second = build()
        assertEquals(first.first, second.first)
        assertEquals(first.second, second.second)
    }
}
