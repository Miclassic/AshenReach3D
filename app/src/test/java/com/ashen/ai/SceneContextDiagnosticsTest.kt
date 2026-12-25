package com.ashen.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneContextDiagnosticsTest {
    @Test fun reportsObjectIdMeshBoundsAndTextureState() {
        val mesh = JSONObject()
            .put("id", "mesh-oval-7")
            .put("name", "Suspicious floating oval")
            .put("positions", JSONArray(listOf(-1.0, -0.2, -0.5, 1.0, 0.2, 0.5, 0.0, 0.0, 0.0)))
            .put("indices", JSONArray(listOf(0, 1, 2)))
            .put("normals", JSONArray(List(3) { listOf(0.0, 1.0, 0.0) }.flatten()))
            .put("uvs", JSONArray(listOf(0.0, 0.0, 1.0, 1.0, 0.5, 0.5)))
        val item = JSONObject()
            .put("id", 47).put("name", "Black oval")
            .put("x", 0.0).put("y", 2.4).put("z", -0.3)
            .put("rotationX", 0.0).put("rotationY", 0.0).put("rotationZ", 0.0)
            .put("scale", 1.0).put("meshType", 0)
            .put("meshData", mesh)
            .put("textureWidth", 8).put("textureHeight", 8)
            .put("textureRgba", "A".repeat(342) + "==")

        val result = SceneContextDiagnostics.build(JSONObject().put("objects", JSONArray().put(item)))

        assertTrue(result.contains("id=47"))
        assertTrue(result.contains("meshName=\"Suspicious floating oval\""))
        assertTrue(result.contains("localBoundsMin=(-1.0000,-0.2000,-0.5000)"))
        assertTrue(result.contains("localBoundsMax=(1.0000,0.2000,0.5000)"))
        assertTrue(result.contains("localSize=(2.0000,0.4000,1.0000)"))
        assertTrue(result.contains("texture=данные RGBA присутствуют; размер 8x8"))
        assertTrue(result.contains("materialAssignment=НЕ ХРАНИТСЯ"))
        assertTrue(result.contains("creationSource=не записывается"))
    }

    @Test fun explicitlyReportsMissingMeshAndTextureInsteadOfInventingThem() {
        val item = JSONObject().put("id", 5).put("name", "Ground").put("meshType", 3)
        val result = SceneContextDiagnostics.build(JSONObject().put("objects", JSONArray().put(item)))

        assertTrue(result.contains("id=5"))
        assertTrue(result.contains("customMesh=нет"))
        assertTrue(result.contains("texture=нет сохранённой текстуры"))
        assertTrue(result.contains("встроенный цвет пола"))
        assertFalse(result.contains("material=Ground"))
    }
}
