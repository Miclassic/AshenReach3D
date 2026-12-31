package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs

/**
 * Converts model-produced scene plans to the exact schema consumed by Ella Studio.
 * It also recovers complete mesh actions from a provider response cut off at its
 * output-token limit. Only complete JSON action objects are ever forwarded.
 */
object SceneActionNormalizer {
    fun parseCompletion(content: String, allowPartial: Boolean = false): JSONObject? {
        val completeJson = extractFirstJsonObject(content)
        if (!completeJson.isNullOrBlank()) {
            val parsed = try { JSONObject(completeJson) } catch (_: Throwable) { null }
            if (parsed != null) {
                normalizeCompletionSchema(parsed)
                return parsed
            }
        }
        if (!allowPartial) return null

        val recovered = extractCompleteArrayObjects(content, "scene_actions").let { native ->
            if (native.length() > 0) native else extractCompleteArrayObjects(content, "actions")
                .let(::extractSceneOperations)
        }
        if (recovered.length() == 0) return null
        val root = JSONObject()
        listOf("reply", "details", "important", "watch").forEach { key ->
            readJsonStringField(content, key)?.let { root.put(key, it) }
        }
        root.put("actions", JSONArray())
        root.put("scene_actions", normalizeSceneActions(recovered))
        root.put("_ella_partial_recovery", true)
        return root
    }

    /**
     * Provider schemas are not always consistent: some put editor commands in
     * "actions" beside Android accessibility actions. Split only known Studio
     * operations; never forward arbitrary/unknown actions to the scene editor.
     */
    fun normalizeCompletionSchema(root: JSONObject): JSONObject {
        val nativeScene = root.optJSONArray("scene_actions")
        val androidActions = root.optJSONArray("actions")
        if (nativeScene != null && nativeScene.length() > 0) {
            root.put("scene_actions", normalizeSceneActions(nativeScene))
            return root
        }
        if (androidActions == null) {
            if (nativeScene != null) root.put("scene_actions", JSONArray())
            return root
        }
        val scene = extractSceneOperations(androidActions)
        val remaining = JSONArray()
        for (index in 0 until androidActions.length()) {
            val item = androidActions.optJSONObject(index) ?: continue
            if (!isSceneOperation(item)) remaining.put(item)
        }
        if (scene.length() > 0) root.put("scene_actions", normalizeSceneActions(scene))
        else if (nativeScene != null) root.put("scene_actions", JSONArray())
        root.put("actions", remaining)
        return root
    }

    private fun extractSceneOperations(source: JSONArray): JSONArray {
        val result = JSONArray()
        for (index in 0 until source.length()) {
            val item = source.optJSONObject(index) ?: continue
            if (isSceneOperation(item)) result.put(item)
        }
        return result
    }

    private fun isSceneOperation(action: JSONObject): Boolean {
        val type = action.optString("type").ifBlank {
            action.optString("action").ifBlank { action.optString("op") }
        }.trim().lowercase()
        return type in setOf(
            "procedural_mesh", "mesh", "create_mesh", "create_procedural_mesh", "proceduralmesh",
            "set_mesh", "add_object", "transform_object", "select_object",
            "rename_object", "delete_object", "set_material"
        )
    }

    fun normalizeSceneActions(source: JSONArray): JSONArray {
        val result = JSONArray()
        val fallbackAssembly = "ella-photo-model"
        for (index in 0 until source.length()) {
            val original = source.optJSONObject(index) ?: continue
            val action = try { JSONObject(original.toString()) } catch (_: Throwable) { continue }
            // Provider variants often wrap mesh parameters in "params". Flatten
            // them into the Studio contract while preserving explicit root values.
            // Keep the original params object for diagnostics/replay.
            val nestedParams = action.optJSONObject("params")
            if (nestedParams != null) {
                val keys = nestedParams.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (!action.has(key)) action.put(key, nestedParams.get(key))
                }
            }
            var type = action.optString("type").ifBlank {
                action.optString("action").ifBlank { action.optString("op") }
            }.trim().lowercase()
            if (type in setOf("mesh", "create_mesh", "create_procedural_mesh", "proceduralmesh")) {
                type = "procedural_mesh"
            }
            if (type.isNotBlank()) action.put("type", type)

            val transform = action.optJSONObject("transform")
            val position = action.opt("position")
            val positionArray = position as? JSONArray
            val positionObject = position as? JSONObject
            val coordinates = listOf("x", "y", "z")
            if (positionArray != null && positionArray.length() >= 3) {
                coordinates.forEachIndexed { axis, key ->
                    if (!action.has(key)) action.put(key, positionArray.optDouble(axis, 0.0))
                }
            } else if (positionObject != null) {
                coordinates.forEach { key ->
                    if (!action.has(key) && positionObject.has(key)) action.put(key, positionObject.optDouble(key, 0.0))
                }
            } else if (transform?.optJSONArray("position") != null) {
                val nested = transform.optJSONArray("position")!!
                if (nested.length() >= 3) coordinates.forEachIndexed { axis, key ->
                    if (!action.has(key)) action.put(key, nested.optDouble(axis, 0.0))
                }
            }
            if (transform != null) {
                coordinates.forEach { key ->
                    if (!action.has(key) && transform.has(key)) action.put(key, transform.optDouble(key, 0.0))
                }
            }

            val rotationValue = action.opt("rotation") ?: transform?.opt("rotation")
            val rotationArray = rotationValue as? JSONArray
            val rotationObject = rotationValue as? JSONObject
            if (rotationArray != null && rotationArray.length() >= 3) {
                val values = (0..2).map { rotationArray.optDouble(it, 0.0) }
                val degrees = values.any { abs(it) > (2.0 * PI + 0.001) }
                listOf("rotation_x", "rotation_y", "rotation_z").forEachIndexed { axis, key ->
                    if (!action.has(key)) action.put(key, if (degrees) values[axis] * PI / 180.0 else values[axis])
                }
            } else if (rotationObject != null) {
                val values = listOf("x", "y", "z").map { rotationObject.optDouble(it, 0.0) }
                val degrees = values.any { abs(it) > (2.0 * PI + 0.001) }
                listOf("rotation_x", "rotation_y", "rotation_z").forEachIndexed { axis, key ->
                    if (!action.has(key)) action.put(key, if (degrees) values[axis] * PI / 180.0 else values[axis])
                }
            }
            action.remove("position")
            action.remove("rotation")
            if (type == "procedural_mesh" && action.optString("assembly_id").isBlank()) {
                action.put("assembly_id", fallbackAssembly)
            }
            result.put(action)
        }
        return result
    }

    private fun extractFirstJsonObject(source: String): String? {
        val start = source.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until source.length) {
            val ch = source[index]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(start, index + 1)
                }
            }
        }
        return null
    }

    private fun extractCompleteArrayObjects(source: String, key: String): JSONArray {
        val result = JSONArray()
        val keyIndex = source.indexOf("\"$key\"")
        if (keyIndex < 0) return result
        val arrayStart = source.indexOf('[', keyIndex)
        if (arrayStart < 0) return result
        var objectDepth = 0
        var objectStart = -1
        var inString = false
        var escaped = false
        for (index in arrayStart + 1 until source.length) {
            val ch = source[index]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> {
                    if (objectDepth == 0) objectStart = index
                    objectDepth++
                }
                '}' -> {
                    if (objectDepth > 0) {
                        objectDepth--
                        if (objectDepth == 0 && objectStart >= 0) {
                            val candidate = source.substring(objectStart, index + 1)
                            try { result.put(JSONObject(candidate)) } catch (_: Throwable) { }
                            objectStart = -1
                        }
                    }
                }
                ']' -> if (objectDepth == 0) return result
            }
        }
        return result
    }

    private fun readJsonStringField(source: String, key: String): String? {
        val keyIndex = source.indexOf("\"$key\"")
        if (keyIndex < 0) return null
        val colon = source.indexOf(':', keyIndex + key.length + 2)
        if (colon < 0) return null
        var start = colon + 1
        while (start < source.length && source[start].isWhitespace()) start++
        if (start >= source.length || source[start] != '"') return null
        var escaped = false
        for (index in start + 1 until source.length) {
            val ch = source[index]
            if (escaped) escaped = false
            else if (ch == '\\') escaped = true
            else if (ch == '"') {
                val literal = source.substring(start, index + 1)
                return try { JSONArray("[$literal]").getString(0) } catch (_: Throwable) { null }
            }
        }
        return null
    }
}
