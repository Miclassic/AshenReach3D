package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScenePlanQualityGateTest {
    private fun mesh(shape: String) = JSONObject()
        .put("type", "procedural_mesh")
        .put("shape", shape)

    @Test
    fun rejectsComplexAssemblyMadeAlmostEntirelyFromBoxes() {
        val actions = JSONArray()
        repeat(6) { actions.put(mesh("beveled_box")) }
        val result = ScenePlanQualityGate.assess(actions)
        assertFalse(result.accepted)
        assertTrue(result.boxLikeRatio >= 0.75)
        assertTrue(result.reason.contains("коробчатых"))
    }

    @Test
    fun treatsMissingShapeAsTheFactoryDefaultRoundedBox() {
        val actions = JSONArray()
        repeat(5) { actions.put(JSONObject().put("type", "procedural_mesh")) }
        val result = ScenePlanQualityGate.assess(actions)
        assertFalse(result.accepted)
        assertTrue(result.boxLikeCount == 5)
    }

    @Test
    fun acceptsAssemblyWithDifferentGeometryFamilies() {
        val actions = JSONArray()
            .put(mesh("rounded_box"))
            .put(mesh("rounded_box"))
            .put(mesh("lathe"))
            .put(mesh("lathe"))
            .put(mesh("smooth_sweep"))
            .put(mesh("extrude"))
        val result = ScenePlanQualityGate.assess(actions)
        assertTrue(result.accepted)
        assertTrue(result.nonBoxCount >= 2)
    }

    @Test
    fun doesNotRejectSmallOrSinglePrimitiveRequests() {
        val actions = JSONArray()
            .put(mesh("box"))
            .put(mesh("box"))
            .put(mesh("box"))
        assertTrue(ScenePlanQualityGate.assess(actions).accepted)
    }

    @Test
    fun ignoresNonMeshSceneActions() {
        val actions = JSONArray()
            .put(JSONObject().put("type", "set_camera"))
            .put(mesh("box"))
            .put(mesh("box"))
            .put(mesh("box"))
            .put(mesh("box"))
            .put(mesh("box"))
        assertFalse(ScenePlanQualityGate.assess(actions).accepted)
    }
}
