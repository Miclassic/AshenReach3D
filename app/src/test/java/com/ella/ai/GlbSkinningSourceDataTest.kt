package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

class GlbSkinningSourceDataTest {
    private fun identity() = listOf(
        1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 0f,0f,0f,1f
    )

    @Test fun roundTripsMeshAndBothCoordinateMatrices() {
        val mesh = MeshData(
            id = "source-seat",
            name = "Seat source",
            positions = listOf(0f,0f,0f, 1f,0f,0f, 0f,1f,0f),
            indices = listOf(0,1,2),
            normals = listOf(0f,0f,1f, 0f,0f,1f, 0f,0f,1f),
            uvs = listOf(0f,0f, 1f,0f, 0f,1f)
        )
        val normalization = identity().toMutableList().apply { this[0] = 2f; this[12] = -1f }
        val original = GlbSkinningSourceData(mesh, identity(), normalization)
        val restored = GlbSkinningSourceData.fromJsonString(original.toJsonString())
        assertEquals(mesh.id, restored.mesh.id)
        assertEquals(mesh.positions, restored.mesh.positions)
        assertEquals(mesh.indices, restored.mesh.indices)
        assertEquals(identity(), restored.nodeWorldMatrix)
        assertEquals(normalization, restored.modelNormalizationMatrix)
    }

    @Test fun rejectsMalformedMatricesAndUnsupportedVersion() {
        val source = GlbSkinningSourceData(
            MeshData(positions=listOf(0f,0f,0f, 1f,0f,0f, 0f,1f,0f), indices=listOf(0,1,2)),
            identity(), identity()
        ).toJsonString()
        val malformed = JSONObject(source).put("nodeWorldMatrix", JSONArray().put(1)).toString()
        try {
            GlbSkinningSourceData.fromJsonString(malformed)
            throw AssertionError("Expected malformed matrix to be rejected")
        } catch (_: IllegalArgumentException) {
        } catch (_: org.json.JSONException) {
        }
        try {
            GlbSkinningSourceData.fromJsonString(JSONObject(source).put("version", 9).toString())
            throw AssertionError("Expected unsupported version to be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }
}
