package com.ella.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class Hunyuan3dClientTest {
    @Test fun payloadMatchesTencentShapeGenerationSignature() {
        val payload = Hunyuan3dClient.buildPayload(JSONObject().put("path", "tmp/input.png"))
        val data = payload.getJSONArray("data")
        assertEquals(13, data.length())
        assertEquals(JSONObject.NULL, data.get(0))
        assertEquals("tmp/input.png", data.getJSONObject(1).getString("path"))
        assertEquals(JSONObject.NULL, data.get(2))
        assertEquals(JSONObject.NULL, data.get(3))
        assertEquals(JSONObject.NULL, data.get(4))
        assertEquals(JSONObject.NULL, data.get(5))
        assertEquals(30, data.getInt(6))
        assertEquals(5.0, data.getDouble(7), 0.0)
        assertEquals(1234, data.getInt(8))
        assertEquals(256, data.getInt(9))
        assertEquals(true, data.getBoolean(10))
        assertEquals(8000, data.getInt(11))
        assertEquals(true, data.getBoolean(12))
    }

    @Test fun discoversShapeGenerationQueueIndexFromGradioConfig() {
        val config = JSONObject().put("dependencies", org.json.JSONArray()
            .put(JSONObject().put("id", 2).put("api_name", "other"))
            .put(JSONObject().put("id", 7).put("api_name", "shape_generation")))
        assertEquals(7, Hunyuan3dClient.findShapeGenerationFnIndex(config))
    }

    @Test fun rejectsConfigWithoutShapeGenerationEndpoint() {
        val config = JSONObject().put("dependencies", org.json.JSONArray()
            .put(JSONObject().put("id", 2).put("api_name", "other")))
        assertThrows(IllegalStateException::class.java) {
            Hunyuan3dClient.findShapeGenerationFnIndex(config)
        }
    }

    @Test fun buildsGradioQueueJoinPayloadWithDiscoveredFunctionIndex() {
        val input = Hunyuan3dClient.buildPayload(JSONObject().put("path", "tmp/input.png"))
        val queue = Hunyuan3dClient.buildQueuePayload(input, 7, "session-123")
        assertEquals(7, queue.getInt("fn_index"))
        assertEquals("session-123", queue.getString("session_hash"))
        assertEquals(13, queue.getJSONArray("data").length())
    }

    @Test fun usesGradioFourQueueRoutes() {
        assertEquals("https://tencent-hunyuan3d-2.hf.space/upload", Hunyuan3dClient.uploadEndpoint())
        assertEquals("https://tencent-hunyuan3d-2.hf.space/config", Hunyuan3dClient.configEndpoint())
        assertEquals("https://tencent-hunyuan3d-2.hf.space/queue/join", Hunyuan3dClient.queueJoinEndpoint())
        assertEquals("https://tencent-hunyuan3d-2.hf.space/queue/data?session_hash=session-123",
            Hunyuan3dClient.queueDataEndpoint("session-123"))
    }

    @Test fun validatesGlbHeaderAndDeclaredLength() {
        val bytes = ByteArray(20)
        bytes[0] = 0x67; bytes[1] = 0x6c; bytes[2] = 0x54; bytes[3] = 0x46
        bytes[4] = 2; bytes[8] = 20
        Hunyuan3dClient.validateGlb(bytes)
    }

    @Test fun rejectsNonGlbAndMismatchedLength() {
        assertThrows(IllegalArgumentException::class.java) {
            Hunyuan3dClient.validateGlb(ByteArray(20))
        }
        val bytes = ByteArray(20)
        bytes[0] = 0x67; bytes[1] = 0x6c; bytes[2] = 0x54; bytes[3] = 0x46
        bytes[4] = 2; bytes[8] = 21
        assertThrows(IllegalArgumentException::class.java) {
            Hunyuan3dClient.validateGlb(bytes)
        }
    }
}
