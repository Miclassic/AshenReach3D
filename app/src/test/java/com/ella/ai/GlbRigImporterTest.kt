package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GlbRigImporterTest {
    private fun glb(json: JSONObject, binary: ByteArray = ByteArray(0)): ByteArray {
        val jsonBytes = json.toString().toByteArray(Charsets.UTF_8)
        val paddedJson = jsonBytes + ByteArray((4 - jsonBytes.size % 4) % 4) { 0x20 }
        val paddedBin = binary + ByteArray((4 - binary.size % 4) % 4)
        val total = 12 + 8 + paddedJson.size + if (binary.isNotEmpty()) 8 + paddedBin.size else 0
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67); out.putInt(2); out.putInt(total)
        out.putInt(paddedJson.size); out.putInt(0x4E4F534A); out.put(paddedJson)
        if (binary.isNotEmpty()) { out.putInt(paddedBin.size); out.putInt(0x004E4942); out.put(paddedBin) }
        return out.array()
    }

    private fun rigJson() = JSONObject()
        .put("asset", JSONObject().put("version", "2.0"))
        .put("nodes", JSONArray()
            .put(JSONObject().put("name", "Root").put("children", JSONArray().put(1)))
            .put(JSONObject().put("name", "Hand").put("translation", JSONArray(listOf(0.0, 1.0, 0.0)))))
        .put("skins", JSONArray().put(JSONObject().put("name", "Body").put("skeleton", 0).put("joints", JSONArray().put(0).put(1))))
        .put("animations", JSONArray())

    @Test fun readsJointHierarchyAndDefaultInverseBindMatrices() {
        val rig = GlbRigImporter.read(glb(rigJson()))
        assertEquals(2, rig.nodes.size)
        assertEquals(0, rig.nodes[1].parentIndex)
        assertEquals("Hand", rig.nodes[1].name)
        assertEquals(listOf(0, 1), rig.skins.single().joints)
        assertEquals(2, rig.skins.single().inverseBindMatrices.size)
        assertEquals(1f, rig.skins.single().inverseBindMatrices[0][0], 0.0001f)
        assertTrue(rig.animations.isEmpty())
    }

    @Test fun readsAnimationClipTimesAndTranslationChannels() {
        val binary = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(0f).putFloat(1.25f)
            .putFloat(0f).putFloat(0.5f).putFloat(0f)
            .putFloat(0f).putFloat(1f).putFloat(0f).array()
        val json = JSONObject()
            .put("asset", JSONObject().put("version", "2.0"))
            .put("buffers", JSONArray().put(JSONObject().put("byteLength", binary.size)))
            .put("bufferViews", JSONArray()
                .put(JSONObject().put("buffer", 0).put("byteOffset", 0).put("byteLength", 8))
                .put(JSONObject().put("buffer", 0).put("byteOffset", 8).put("byteLength", 24)))
            .put("accessors", JSONArray()
                .put(JSONObject().put("bufferView", 0).put("componentType", 5126).put("count", 2).put("type", "SCALAR"))
                .put(JSONObject().put("bufferView", 1).put("componentType", 5126).put("count", 2).put("type", "VEC3")))
            .put("nodes", JSONArray().put(JSONObject().put("name", "Root")))
            .put("animations", JSONArray().put(JSONObject().put("name", "Reach")
                .put("samplers", JSONArray().put(JSONObject().put("input", 0).put("output", 1).put("interpolation", "LINEAR")))
                .put("channels", JSONArray().put(JSONObject().put("sampler", 0)
                    .put("target", JSONObject().put("node", 0).put("path", "translation"))))))
        val clip = GlbRigImporter.read(glb(json, binary)).animations.single()
        assertEquals("Reach", clip.name)
        assertEquals(1.25f, clip.durationSeconds, 0.0001f)
        assertEquals(listOf(0f, 1.25f), clip.samplers.single().inputTimes)
        assertEquals(3, clip.samplers.single().componentCount)
        assertEquals("translation", clip.channels.single().path)
        assertEquals(0, clip.channels.single().targetNode)
        val restored = GlbRigImporter.fromJsonString(
            GlbRigImporter.toJsonString(GlbRigImporter.read(glb(json, binary)))
        )
        assertEquals(clip, restored.animations.single())
    }

    private fun skinnedMeshGlb(jointIndex: Int = 1): ByteArray {
        val binary = ByteBuffer.allocate(102).order(ByteOrder.LITTLE_ENDIAN).apply {
            putFloat(0f); putFloat(0f); putFloat(0f)
            putFloat(1f); putFloat(0f); putFloat(0f)
            putFloat(0f); putFloat(1f); putFloat(0f)
            repeat(3) { put(jointIndex.toByte()).put(0).put(0).put(0) }
            repeat(3) { putFloat(0.25f).putFloat(0.75f).putFloat(0f).putFloat(0f) }
            putShort(0); putShort(1); putShort(2)
        }.array()
        val json = JSONObject()
            .put("asset", JSONObject().put("version", "2.0"))
            .put("buffers", JSONArray().put(JSONObject().put("byteLength", binary.size)))
            .put("bufferViews", JSONArray()
                .put(JSONObject().put("buffer", 0).put("byteOffset", 0).put("byteLength", 36))
                .put(JSONObject().put("buffer", 0).put("byteOffset", 36).put("byteLength", 12))
                .put(JSONObject().put("buffer", 0).put("byteOffset", 48).put("byteLength", 48))
                .put(JSONObject().put("buffer", 0).put("byteOffset", 96).put("byteLength", 6)))
            .put("accessors", JSONArray()
                .put(JSONObject().put("bufferView", 0).put("componentType", 5126).put("count", 3).put("type", "VEC3"))
                .put(JSONObject().put("bufferView", 1).put("componentType", 5121).put("count", 3).put("type", "VEC4"))
                .put(JSONObject().put("bufferView", 2).put("componentType", 5126).put("count", 3).put("type", "VEC4"))
                .put(JSONObject().put("bufferView", 3).put("componentType", 5123).put("count", 3).put("type", "SCALAR")))
            .put("nodes", JSONArray()
                .put(JSONObject().put("name", "Root").put("children", JSONArray().put(1)))
                .put(JSONObject().put("name", "SkinnedBody").put("mesh", 0).put("skin", 0)))
            .put("skins", JSONArray().put(JSONObject().put("name", "Body").put("skeleton", 0)
                .put("joints", JSONArray().put(0).put(1))))
            .put("meshes", JSONArray().put(JSONObject().put("name", "BodyMesh").put("primitives", JSONArray()
                .put(JSONObject().put("attributes", JSONObject()
                    .put("POSITION", 0).put("JOINTS_0", 1).put("WEIGHTS_0", 2))
                    .put("indices", 3)))))
        return glb(json, binary)
    }
    @Test fun importsFourJointIndicesAndNormalizesVertexWeights() {
        val binding = GlbRigImporter.read(skinnedMeshGlb()).meshSkinBindings.single()
        assertEquals(1, binding.nodeIndex)
        assertEquals(0, binding.meshIndex)
        assertEquals(0, binding.skinIndex)
        assertEquals(0, binding.primitiveIndex)
        assertEquals(3, binding.influences.size)
        assertEquals(listOf(1, 0, 0, 0), binding.influences.first().joints)
        assertEquals(1f, binding.influences.first().weights.sum(), 0.0001f)
        assertEquals(0.25f, binding.influences.first().weights[0], 0.0001f)
        assertEquals(0.75f, binding.influences.first().weights[1], 0.0001f)
        val renderPart = GlbImporter.read(skinnedMeshGlb()).single()
        assertEquals(binding.nodeIndex, renderPart.nodeIndex)
        assertEquals(binding.meshIndex, renderPart.meshIndex)
        assertEquals(binding.primitiveIndex, renderPart.primitiveIndex)
    }

    @Test fun serializesPerPrimitiveSkinBindingsAndVertexInfluences() {
        val rig = GlbRigImporter.read(skinnedMeshGlb())
        val serialized = JSONObject(GlbRigImporter.toJsonString(rig))
        val binding = serialized.getJSONArray("meshSkinBindings").getJSONObject(0)
        assertEquals(1, binding.getInt("nodeIndex"))
        assertEquals(0, binding.getInt("meshIndex"))
        assertEquals(0, binding.getInt("skinIndex"))
        assertEquals(0, binding.getInt("primitiveIndex"))
        assertEquals(3, binding.getJSONArray("influences").length())
        val influence = binding.getJSONArray("influences").getJSONObject(0)
        assertEquals(1, influence.getJSONArray("joints").getInt(0))
        assertEquals(0.25, influence.getJSONArray("weights").getDouble(0), 0.0001)
        assertEquals(0.75, influence.getJSONArray("weights").getDouble(1), 0.0001)
    }

    @Test fun restoresSerializedRigForSceneReload() {
        val original = GlbRigImporter.read(skinnedMeshGlb())
        val restored = GlbRigImporter.fromJsonString(GlbRigImporter.toJsonString(original))
        assertEquals(original.nodes, restored.nodes)
        assertEquals(original.skins, restored.skins)
        assertEquals(original.meshSkinBindings, restored.meshSkinBindings)
        assertEquals(3, restored.meshSkinBindings.single().influences.size)
    }

    @Test fun rejectsCorruptSerializedRigSnapshot() {
        val serialized = GlbRigImporter.toJsonString(GlbRigImporter.read(skinnedMeshGlb()))
        val corrupt = serialized.replace("\\"schemaVersion\\":1", "\\"schemaVersion\\":99")
        assertRejectedJson(corrupt)
    }

    private fun assertRejectedJson(json: String) {
        try {
            GlbRigImporter.fromJsonString(json)
            fail("Expected malformed rig snapshot to be rejected")
        } catch (_: IllegalArgumentException) {
        } catch (_: org.json.JSONException) {
        }
    }

    @Test fun rejectsSkinVertexReferencingMissingJoint() {
        assertRejected(skinnedMeshGlb(jointIndex = 2))
    }

    @Test fun rejectsDuplicateJointAndInvalidHierarchy() {
        val duplicate = rigJson()
        duplicate.getJSONArray("skins").getJSONObject(0).put("joints", JSONArray().put(0).put(0))
        assertRejected(glb(duplicate))
        val badParent = rigJson()
        badParent.getJSONArray("nodes").getJSONObject(0).put("children", JSONArray().put(9))
        assertRejected(glb(badParent))
    }

    private fun assertRejected(bytes: ByteArray) {
        try {
            GlbRigImporter.read(bytes)
            fail("Expected malformed rig to be rejected")
        } catch (_: IllegalArgumentException) {
        } catch (_: org.json.JSONException) {
        }
    }
}
