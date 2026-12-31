package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SceneActionNormalizerTest {

    @Test fun migratesSceneCommandsFromActionsWithoutLosingAndroidActions() {
        val parsed = SceneActionNormalizer.parseCompletion("""{
            "reply":"plan",
            "actions":[
                {"type":"procedural_mesh","shape":"ellipsoid","name":"eyeball","position":[0,0,0]},
                {"type":"open_app","package":"com.example.app","app_name":"Example"},
                {"type":"set_material","target":"eyeball","material":"ivory"}
            ]
        }""")!!
        val scene = parsed.getJSONArray("scene_actions")
        val android = parsed.getJSONArray("actions")
        assertEquals(2, scene.length())
        assertEquals("procedural_mesh", scene.getJSONObject(0).getString("type"))
        assertEquals("set_material", scene.getJSONObject(1).getString("type"))
        assertEquals(1, android.length())
        assertEquals("open_app", android.getJSONObject(0).getString("type"))
    }

    @Test fun fillsEmptySceneActionsFromMixedActionsArray() {
        val parsed = SceneActionNormalizer.parseCompletion("""{
            "scene_actions":[],
            "actions":[
                {"action":"procedural_mesh","shape":"ellipsoid","name":"iris"},
                {"type":"click_text","text":"Continue"}
            ]
        }""")!!
        assertEquals(1, parsed.getJSONArray("scene_actions").length())
        assertEquals("ella-photo-model", parsed.getJSONArray("scene_actions")
            .getJSONObject(0).getString("assembly_id"))
        assertEquals("click_text", parsed.getJSONArray("actions").getJSONObject(0).getString("type"))
    }

    @Test fun leavesAndroidOnlyActionsUntouchedWhenNoSceneCommandsExist() {
        val parsed = SceneActionNormalizer.parseCompletion("""{
            "actions":[{"type":"open_app","package":"x","app_name":"X"}]
        }""")!!
        assertFalse(parsed.has("scene_actions"))
        assertEquals(1, parsed.getJSONArray("actions").length())
    }

    @Test fun partialRecoveryAcceptsLegacyActionsArrayButOnlyKnownSceneOperations() {
        val truncated = """{"reply":"partial","actions":[
            {"type":"procedural_mesh","shape":"ellipsoid","name":"sclera"},
            {"type":"input_text","text":"not a scene action"},
            {"type":"add_object","name":"eye_root","primitive":"sphere"
        """
        val parsed = SceneActionNormalizer.parseCompletion(truncated, allowPartial = true)!!
        val scene = parsed.getJSONArray("scene_actions")
        assertEquals(1, scene.length())
        assertEquals("sclera", scene.getJSONObject(0).getString("name"))
        assertTrue(parsed.optBoolean("_ella_partial_recovery"))
    }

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

    @Test fun flattensNestedParamsForEllipsoidAndLatheWithoutOverridingRootValues() {
        val raw = JSONArray()
            .put(JSONObject()
                .put("type", "procedural_mesh").put("shape", "ellipsoid")
                .put("name", "sclera").put("assembly_id", "eye-assembly")
                .put("x", 1.25)
                .put("params", JSONObject()
                    .put("radius_x", 0.42).put("radius_y", 0.31).put("radius_z", 0.28)
                    .put("segments", 24).put("rings", 16).put("x", 9.0)))
            .put(JSONObject()
                .put("type", "procedural_mesh").put("shape", "lathe")
                .put("params", JSONObject()
                    .put("name", "cornea").put("assembly_id", "eye-assembly")
                    .put("profile", JSONArray()
                        .put(JSONArray(listOf(0.0, -0.08)))
                        .put(JSONArray(listOf(0.12, -0.04)))
                        .put(JSONArray(listOf(0.16, 0.0)))
                        .put(JSONArray(listOf(0.12, 0.04)))
                        .put(JSONArray(listOf(0.0, 0.08)))
                    ).put("segments", 24)))
        val normalized = SceneActionNormalizer.normalizeSceneActions(raw)
        assertEquals(2, normalized.length())
        val ellipsoid = normalized.getJSONObject(0)
        assertEquals(0.42, ellipsoid.getDouble("radius_x"), 1e-6)
        assertEquals(1.25, ellipsoid.getDouble("x"), 1e-6)
        assertEquals("eye-assembly", ellipsoid.getString("assembly_id"))
        assertTrue(ellipsoid.has("params"))
        val lathe = normalized.getJSONObject(1)
        assertEquals("cornea", lathe.getString("name"))
        assertEquals("eye-assembly", lathe.getString("assembly_id"))
        assertEquals(5, lathe.getJSONArray("profile").length())
        for (index in 0 until normalized.length()) {
            val mesh = ProceduralMeshFactory.fromAction(normalized.getJSONObject(index))
            assertTrue(mesh.validate().isEmpty())
            assertTrue(MeshQualityAnalyzer.inspect(mesh).isUsable)
        }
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
        val boxParts = List(6) { index ->
            ProceduralMeshFactory.fromAction(JSONObject()
                .put("type", "procedural_mesh").put("shape", "box")
                .put("name", "box-$index").put("width", 0.3).put("height", 0.4).put("depth", 0.2))
        }
        val result = ImageModelGeometryGate.assess(boxParts)
        assertFalse(result.accepted)
        // Six tessellated hard boxes exceed the triangle threshold, but their normals
        // still describe only six planar directions and must fail the smoothness gate.
        assertTrue(result.totalTriangles >= 600)
        assertEquals(0, result.detailedMeshCount)
    }

    @Test fun photoGeometryGateRejectsBevelledBoxesWithMostlyFlatFaces() {
        val bevelledParts = List(6) { index ->
            ProceduralMeshFactory.fromAction(JSONObject()
                .put("type", "procedural_mesh").put("shape", "beveled_box")
                .put("name", "bevelled-$index")
                .put("width", 0.3).put("height", 0.4).put("depth", 0.2)
                .put("bevel", 0.04).put("segments", 3))
        }
        val result = ImageModelGeometryGate.assess(bevelledParts)
        assertFalse(result.accepted)
        assertTrue("curved surface ratio was ${result.curvedSurfaceRatio}", result.curvedSurfaceRatio < 0.35)
        assertEquals(0, result.detailedMeshCount)
    }

    @Test fun photoGeometryGateAcceptsDenseMultiPartMeshes() {
        val denseParts = List(6) { index ->
            ProceduralMeshFactory.fromAction(JSONObject()
                .put("type", "procedural_mesh").put("shape", "ellipsoid")
                .put("name", "detailed-$index")
                .put("radius_x", 0.12).put("radius_y", 0.18).put("radius_z", 0.1)
                .put("segments", 24).put("rings", 16))
        }
        val result = ImageModelGeometryGate.assess(denseParts)
        assertTrue(result.reason, result.accepted)
        assertTrue(result.totalTriangles >= 600)
        assertEquals(6, result.detailedMeshCount)
    }
}
