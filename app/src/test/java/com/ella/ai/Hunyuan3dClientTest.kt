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

    @Test fun discoversShapeGenerationApiFromGradioInfo() {
        val info = JSONObject().put("named_endpoints", JSONObject()
            .put("/other", JSONObject())
            .put("/shape_generation", JSONObject()))
        assertEquals("shape_generation", Hunyuan3dClient.findShapeGenerationApi(info))
    }

    @Test fun rejectsGradioInfoWithoutShapeGenerationEndpoint() {
        val info = JSONObject().put("named_endpoints", JSONObject().put("/other", JSONObject()))
        assertThrows(IllegalStateException::class.java) {
            Hunyuan3dClient.findShapeGenerationApi(info)
        }
    }

    @Test fun usesCurrentGradioApiRoutes() {
        assertEquals("https://tencent-hunyuan3d-2.hf.space/gradio_api/upload", Hunyuan3dClient.uploadEndpoint())
        assertEquals(
            listOf(
                "https://tencent-hunyuan3d-2.hf.space/gradio_api/upload",
                "https://tencent-hunyuan3d-2.hf.space/upload"
            ),
            Hunyuan3dClient.uploadEndpoints()
        )
        assertEquals("https://tencent-hunyuan3d-2.hf.space/gradio_api/info", Hunyuan3dClient.apiInfoEndpoint())
        assertEquals("https://tencent-hunyuan3d-2.hf.space/gradio_api/call/shape_generation",
            Hunyuan3dClient.callEndpoint("shape_generation"))
        assertEquals("https://tencent-hunyuan3d-2.hf.space/gradio_api/call/shape_generation/event-123",
            Hunyuan3dClient.callResultEndpoint("shape_generation", "event-123"))
        assertEquals("https://tencent-hunyuan3d-2.hf.space/gradio_api/file=/tmp/ella/output.glb",
            Hunyuan3dClient.fileEndpoint("/tmp/ella/output.glb"))
    }

    @Test fun uploadWaitTimeoutIsLongerThanPreviousFortyFiveSeconds() {
        assertEquals(180_000, Hunyuan3dClient.UPLOAD_READ_TIMEOUT_MS)
    }

    @Test fun usesHuggingFaceSpacesAgentAuthorizationHeader() {
        assertEquals("X-HF-Authorization", Hunyuan3dClient.HF_AUTH_HEADER)
    }

    @Test fun includesEndpointAndServerBodyForTransientServerErrors() {
        val message = Hunyuan3dClient.formatHttpErrorMessage(
            502, "/gradio_api/upload: upstream connect error or disconnect/reset before headers"
        )
        assertEquals(true, message.contains("HTTP 502"))
        assertEquals(true, message.contains("/gradio_api/upload"))
        assertEquals(true, message.contains("upstream connect error"))
    }

    @Test fun keepsGenericServerErrorReadableWhenBodyIsEmpty() {
        val message = Hunyuan3dClient.formatHttpErrorMessage(503, "")
        assertEquals(true, message.contains("HTTP 503"))
        assertEquals(false, message.contains("Подробности:"))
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
