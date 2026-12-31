package com.ella.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class Hunyuan3dClientTest {
    @Test fun payloadMatchesTencentShapeGenerationSignature() {
        val payload = Hunyuan3dClient.buildPayload(JSONObject().put("path", "tmp/input.png"))
        val data = payload.getJSONArray("data")
        assertEquals(7, data.length())
        assertEquals(JSONObject.NULL, data.get(0))
        assertEquals("tmp/input.png", data.getJSONObject(1).getString("path"))
        assertEquals(50, data.getInt(2))
        assertEquals(5.5, data.getDouble(3), 0.0)
        assertEquals(1234, data.getInt(4))
        assertEquals(256, data.getInt(5))
        assertEquals(true, data.getBoolean(6))
    }

    @Test fun usesGradioFourRoutesFromTencentSpaceRuntime() {
        assertEquals("https://tencent-hunyuan3d-2.hf.space/upload", Hunyuan3dClient.uploadEndpoint())
        assertEquals("https://tencent-hunyuan3d-2.hf.space/run/shape_generation", Hunyuan3dClient.predictEndpoint())
    }

    @Test fun usesGradioFourRoutesFromTencentSpaceRuntime() {
        assertEquals("https://tencent-hunyuan3d-2.hf.space/upload", Hunyuan3dClient.uploadEndpoint())
        assertEquals("https://tencent-hunyuan3d-2.hf.space/run/shape_generation", Hunyuan3dClient.predictEndpoint())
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
