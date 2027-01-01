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
        // Keep seed deterministic: upstream Space currently passes MAX_SEED=1e7
        // (a float) to random.randint when randomize_seed=true, which can fail
        // before GPU generation on modern Python runtimes.
        assertEquals(false, data.getBoolean(12))
    }

    @Test fun formatsEmptyTencentQueueErrorWithTaskIdInsteadOfLiteralNull() {
        val message = Hunyuan3dClient.formatQueueErrorMessage("null", "event-abc")
        assertEquals(true, message.contains("data=null"))
        assertEquals(true, message.contains("event-abc"))
        assertEquals(false, message.endsWith("null"))
    }

    @Test fun preservesTencentQueueErrorTextWhenProvided() {
        val message = Hunyuan3dClient.formatQueueErrorMessage("{\"error\":\"GPU unavailable\"}", "event-xyz")
        assertEquals(true, message.contains("GPU unavailable"))
        assertEquals(true, message.contains("event-xyz"))
    }

    @Test fun usesShapeGenerationApiDeclaredByTencentSpaceSource() {
        assertEquals("shape_generation", Hunyuan3dClient.SHAPE_GENERATION_API)
    }

    @Test fun usesCurrentGradioApiRoutes() {
        assertEquals("https://tencent-hunyuan3d-2.hf.space/upload", Hunyuan3dClient.uploadEndpoint())
        assertEquals(
            listOf("https://tencent-hunyuan3d-2.hf.space/upload"),
            Hunyuan3dClient.uploadEndpoints()
        )
        assertEquals("https://tencent-hunyuan3d-2.hf.space/call/shape_generation",
            Hunyuan3dClient.callEndpoint("shape_generation"))
        assertEquals("https://tencent-hunyuan3d-2.hf.space/call/shape_generation/event-123",
            Hunyuan3dClient.callResultEndpoint("shape_generation", "event-123"))
        assertEquals("https://tencent-hunyuan3d-2.hf.space/file=/tmp/ella/output.glb",
            Hunyuan3dClient.fileEndpoint("/tmp/ella/output.glb"))
    }

    @Test fun prefersCanonicalFileDataPathOverMalformedCallRelativeUrl() {
        val file = JSONObject()
            .put("path", "/tmp/gradio/abc/white_mesh.glb")
            .put("url", "/call/shape/file=/tmp/gradio/abc/white_mesh.glb")
        assertEquals(
            "https://tencent-hunyuan3d-2.hf.space/file=/tmp/gradio/abc/white_mesh.glb",
            Hunyuan3dClient.downloadEndpoint(file)
        )
    }

    @Test fun acceptsOnlyGradioFileRouteWhenPathIsUnavailable() {
        assertEquals(
            "https://tencent-hunyuan3d-2.hf.space/file=/tmp/model.glb",
            Hunyuan3dClient.downloadEndpoint(JSONObject().put("url", "/file=/tmp/model.glb"))
        )
        assertThrows(IllegalArgumentException::class.java) {
            Hunyuan3dClient.downloadEndpoint(JSONObject().put("url", "/call/shape/file=/tmp/model.glb"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Hunyuan3dClient.downloadEndpoint(JSONObject().put("url", "https://example.com/file=/tmp/model.glb"))
        }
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


    @Test fun extractsFileDataWrappedByGradioUpdateValue() {
        val result = org.json.JSONArray().put(
            JSONObject()
                .put("__type__", "update")
                .put("value", JSONObject()
                    .put("path", "/tmp/gradio/abc/white_mesh.glb")
                    .put("url", "https://tencent-hunyuan3d-2.hf.space/file=/tmp/gradio/abc/white_mesh.glb")
                    .put("orig_name", "white_mesh.glb")
                    .put("meta", JSONObject().put("_type", "gradio.FileData")))
        )
        val file = Hunyuan3dClient.extractOutputFile(result)
        assertEquals("/tmp/gradio/abc/white_mesh.glb", file.getString("path"))
        assertEquals("https://tencent-hunyuan3d-2.hf.space/file=/tmp/gradio/abc/white_mesh.glb", file.getString("url"))
    }

    @Test fun stillAcceptsDirectFileDataAndStringOutput() {
        val direct = Hunyuan3dClient.extractOutputFile(
            org.json.JSONArray().put(JSONObject().put("path", "/tmp/model.glb"))
        )
        assertEquals("/tmp/model.glb", direct.getString("path"))

        val string = Hunyuan3dClient.extractOutputFile(
            org.json.JSONArray().put("/tmp/model.glb")
        )
        assertEquals("/tmp/model.glb", string.getString("path"))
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
