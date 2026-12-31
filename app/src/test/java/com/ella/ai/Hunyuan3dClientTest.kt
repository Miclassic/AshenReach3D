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
        assertEquals("tmp/input.png", data.getJSONObject(1).getString("path"))
        assertEquals(30, data.getInt(6))
        assertEquals(256, data.getInt(9))
        assertEquals(true, data.getBoolean(10))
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
