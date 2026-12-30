package com.ella.ai

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Ella3dProjectTest {
    private fun archive(manifest: JSONObject, scene: ByteArray = byteArrayOf(1,2,3), extra: Map<String, ByteArray> = emptyMap()): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun add(name: String, data: ByteArray) {
                zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry()
            }
            add("scene.glb", scene)
            add("manifest.json", manifest.toString().toByteArray())
            extra.forEach { (name, data) -> add(name, data) }
        }
        return out.toByteArray()
    }

    private fun validManifest() = JSONObject()
        .put("format", "ella3d")
        .put("schemaVersion", 1)
        .put("name", "Bathroom character")
        .put("parts", JSONArray()
            .put(JSONObject().put("id", "body").put("glbNodeName", "Body").put("name", "Тело")
                .put("role", "character_body").put("editability", "hybrid").put("massKg", 68.0)
                .put("centerOfMass", JSONArray(listOf(0.0, 0.9, 0.0))))
            .put(JSONObject().put("id", "hand").put("glbNodeName", "Hand_R").put("name", "Правая кисть")
                .put("role", "hand").put("parentId", "body").put("editability", "mesh")))

    @Test fun readsSceneSemanticPartsAndPhysicalMetadata() {
        val project = Ella3dProject.read(archive(validManifest(), extra = mapOf(
            "parameters.json" to """{"schemaVersion":1,"armLength":0.62}""".toByteArray()
        )))
        assertEquals("Bathroom character", project.name)
        assertArrayEquals(byteArrayOf(1,2,3), project.sceneGlb)
        assertEquals(2, project.parts.size)
        assertEquals("body", project.parts[1].parentId)
        assertEquals(68f, project.parts[0].massKg!!, 0.001f)
        assertEquals(0.9f, project.parts[0].centerOfMass!![1], 0.001f)
        assertEquals(0.62, project.parameters.getDouble("armLength"), 0.001)
    }

    @Test fun rejectsUnknownSchemaVersion() {
        val manifest = validManifest().put("schemaVersion", 99)
        assertRejected(archive(manifest))
    }

    @Test fun rejectsMissingParentAndHierarchyCycles() {
        val missing = validManifest()
        missing.getJSONArray("parts").getJSONObject(1).put("parentId", "ghost")
        assertRejected(archive(missing))
        val cycle = validManifest()
        cycle.getJSONArray("parts").getJSONObject(0).put("parentId", "hand")
        assertRejected(archive(cycle))
    }

    @Test fun rejectsDuplicatePartIds() {
        val manifest = validManifest()
        manifest.getJSONArray("parts").getJSONObject(1).put("id", "body")
        assertRejected(archive(manifest))
    }

    @Test fun rejectsUnsafeArchivePaths() {
        assertRejected(archive(validManifest(), extra = mapOf("../escape.txt" to byteArrayOf(1))))
    }

    private fun assertRejected(bytes: ByteArray) {
        try {
            Ella3dProject.read(bytes)
            fail("Expected malformed project to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected validation failure.
        } catch (_: org.json.JSONException) {
            // Expected malformed JSON failure.
        }
    }
}
