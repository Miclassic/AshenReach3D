package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SceneActionNormalizerTest {
    @Test fun normalizesActionPositionAndDegreeRotationToStudioContract() {
        val source = JSONObject().put("scene_actions", JSONArray().put(
            JSONObject().put("action", "procedural_mesh")
                .put("name", "goggles").put("shape", "ellipsoid")
                .put("position", JSONArray(listOf(0.1, 1.7, 0.08)))
                .put("rotation", JSONArray(listOf(90, 0, 0)))
        ))
        val normalized = SceneActionNormalizer.normalizeSceneActions(source.getJSONArray("scene_actions"))
        val action = normalized.getJSONObject(0)
        assertEquals("procedural_mesh", action.getString("type"))
        assertEquals(0.1, action.getDouble("x"), 1e-6)
        assertEquals(1.7, action.getDouble("y"), 1e-6)
        assertEquals(0.08, action.getDouble("z"), 1e-6)
        assertEquals(Math.PI / 2.0, action.getDouble("rotation_x"), 1e-6)
        assertEquals("ella-photo-model", action.getString("assembly_id"))
        assertFalse(action.has("position"))
        assertFalse(action.has("rotation"))
    }

    @Test fun normalizedPhotoActionsProduceValidatedEditableMeshes() {
        val raw = JSONArray()
            .put(JSONObject().put("action", "procedural_mesh").put("shape", "ellipsoid")
                .put("name", "head").put("position", JSONArray(listOf(0.0, 1.6, 0.0)))
                .put("radius_x", 0.09).put("radius_y", 0.11).put("radius_z", 0.09))
            .put(JSONObject().put("action", "procedural_mesh").put("shape", "rounded_box")
                .put("name", "jacket").put("position", JSONArray(listOf(0.0, 1.2, 0.0)))
                .put("width", 0.36).put("height", 0.32).put("depth", 0.2).put("bevel", 0.04))
            .put(JSONObject().put("action", "procedural_mesh").put("shape", "torus")
                .put("name", "scarf").put("position", JSONArray(listOf(0.0, 1.45, 0.0)))
                .put("rotation", JSONArray(listOf(90, 0, 0)))
                .put("major_radius", 0.08).put("minor_radius", 0.025))
        val normalized = SceneActionNormalizer.normalizeSceneActions(raw)
        assertEquals(3, normalized.length())
        for (index in 0 until normalized.length()) {
            val mesh = ProceduralMeshFactory.fromAction(normalized.getJSONObject(index))
            assertTrue(mesh.validate().isEmpty())
            assertTrue(MeshQualityAnalyzer.inspect(mesh).isUsable)
        }
    }

    @Test fun acceptsAlreadyNativeTypeAndCoordinatesWithoutChangingRadians() {
        val source = JSONArray().put(JSONObject()
            .put("type", "procedural_mesh").put("shape", "box")
            .put("x", 1.0).put("y", 2.0).put("z", 3.0)
            .put("rotation_y", 1.2).put("assembly_id", "same"))
        val action = SceneActionNormalizer.normalizeSceneActions(source).getJSONObject(0)
        assertEquals(1.2, action.getDouble("rotation_y"), 1e-6)
        assertEquals("same", action.getString("assembly_id"))
    }

    @Test fun recoversOnlyCompleteMeshActionsFromTruncatedProviderJson() {
        val truncated = """{"reply":"model","scene_actions":[
            {"action":"procedural_mesh","shape":"ellipsoid","name":"head","position":[0,1,0],"radius_x":0.2,"radius_y":0.3,"radius_z":0.2},
            {"op":"procedural_mesh","shape":"rounded_box","name":"body","x":0,"y":0.5,"z":0,"width":0.4,"height":0.6,"depth":0.2},
            {"action":"procedural_mesh","shape":"torus","name":"unfinished","position":[0,0,0]
        """
        val parsed = SceneActionNormalizer.parseCompletion(truncated, allowPartial = true)
        assertNotNull(parsed)
        assertTrue(parsed!!.optBoolean("_ella_partial_recovery"))
        val actions = parsed.getJSONArray("scene_actions")
        assertEquals(2, actions.length())
        assertEquals("head", actions.getJSONObject(0).getString("name"))
        assertEquals("procedural_mesh", actions.getJSONObject(1).getString("type"))
    }

    @Test fun rejectsTruncatedResponseWithoutCompleteGeometry() {
        val parsed = SceneActionNormalizer.parseCompletion(
            """{"reply":"no mesh","scene_actions":[{"action":"procedural_mesh","shape":"ellipsoid","position":[0,0,0]""",
            allowPartial = true
        )
        assertNull(parsed)
    }

    @Test fun photoGeometryGateRejectsLowPolyPlaceholderAssembly() {
        val boxLikeParts = List(13) { index ->
            MeshData(
                name = "part-$index",
                positions = listOf(-1f,-1f,-1f, 1f,-1f,-1f, 1f,1f,-1f, -1f,1f,-1f,
                    -1f,-1f,1f, 1f,-1f,1f, 1f,1f,1f, -1f,1f,1f),
                indices = listOf(
                    0,1,2, 0,2,3, 4,6,5, 4,7,6, 0,4,5, 0,5,1,
                    1,5,6, 1,6,2, 2,6,7, 2,7,3, 3,7,4, 3,4,0
                )
            )
        }
        val result = ImageModelGeometryGate.assess(boxLikeParts)
        assertFalse(result.accepted)
        assertTrue(result.totalTriangles < 600)
    }

    @Test fun photoGeometryGateAcceptsDenseMultiPartMeshes() {
        val denseParts = List(6) { index ->
            MeshData(
                name = "detailed-$index",
                positions = listOf(0f,0f,0f, 1f,0f,0f, 0f,1f,0f, 0f,0f,1f),
                indices = buildList {
                    repeat(100) {
                        when (it % 4) {
                            0 -> addAll(listOf(0,1,2))
                            1 -> addAll(listOf(0,1,3))
                            2 -> addAll(listOf(0,2,3))
                            else -> addAll(listOf(1,2,3))
                        }
                    }
                }
            )
        }
        val result = ImageModelGeometryGate.assess(denseParts)
        assertTrue(result.reason, result.accepted)
        assertEquals(600, result.totalTriangles)
        assertEquals(6, result.detailedMeshCount)
    }
}
