package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Completes an unmistakable four-legged chair frame when the model omitted its two side rails.
 * It only acts on assemblies that already contain a seat, backrest, four corner legs and both
 * front/back rails. Generated rails remain ordinary independently editable procedural meshes.
 */
internal object ChairAssemblyCompleter {
    data class Result(val addedParts: Int, val completedAssemblies: Int)

    private data class Part(
        val action: JSONObject,
        val name: String,
        val x: Double,
        val y: Double,
        val z: Double,
        val width: Double,
        val height: Double,
        val depth: Double,
        val scale: Double
    )

    fun complete(actions: JSONArray): Result {
        val groups = linkedMapOf<String, MutableList<JSONObject>>()
        for (i in 0 until actions.length()) {
            val item = actions.optJSONObject(i) ?: continue
            if (item.optString("type") != "procedural_mesh") continue
            val assembly = item.optString("assembly_id").trim()
            if (assembly.isNotBlank()) groups.getOrPut(assembly) { mutableListOf() }.add(item)
        }

        var added = 0
        var completed = 0
        for ((assemblyId, items) in groups) {
            val addedBeforeAssembly = added
            val parts = items.mapNotNull(::readPart)
            val seat = parts.firstOrNull { it.name.contains("seat") } ?: continue
            if (parts.none { it.name.contains("backrest") || it.name == "back" }) continue
            val legs = parts.filter { it.name.contains("leg") }
            if (legs.size < 4) continue
            if (parts.none { it.name.contains("front") && it.name.contains("rail") } ||
                parts.none { it.name.contains("back") && it.name.contains("rail") }) continue
            // Do not guess frame orientation for rotated chair assemblies.
            if (parts.filter { it.name.contains("seat") || it.name.contains("backrest") }.any {
                    abs(rotation(it.action, "rotation_x")) > 0.001 ||
                    abs(rotation(it.action, "rotation_y")) > 0.001 ||
                    abs(rotation(it.action, "rotation_z")) > 0.001
                }) continue

            val corners = legs.map { it to worldCenter(it) }
            val minX = corners.minOf { it.second[0] }
            val maxX = corners.maxOf { it.second[0] }
            val minZ = corners.minOf { it.second[2] }
            val maxZ = corners.maxOf { it.second[2] }
            if (maxX - minX < seat.width * seat.scale * 0.35 ||
                maxZ - minZ < seat.depth * seat.scale * 0.35) continue
            val expectedCorners = listOf(minX to minZ, minX to maxZ, maxX to minZ, maxX to maxZ)
            if (expectedCorners.any { (x, z) -> corners.none { (_, center) ->
                    abs(center[0] - x) <= seat.width * seat.scale * 0.12 &&
                    abs(center[2] - z) <= seat.depth * seat.scale * 0.12
                } }) continue

            val existingNames = parts.map { it.name }.toSet()
            // Side rails must share the vertical level of the existing front/back rails.
            // Deriving their height from the seat alone can place them directly under the seat
            // while the front/back rails are lower, leaving a visually disconnected frame.
            val frameRails = parts.filter {
                it.name.contains("front") && it.name.contains("rail") ||
                    it.name.contains("back") && it.name.contains("rail")
            }
            if (frameRails.size < 2) continue
            val centerY = frameRails.map { it.y }.average()
            val railHeight = frameRails.map { it.height * it.scale }.average()
                .coerceIn(0.018, 0.06)
            val legWidth = legs.map { it.width * it.scale }.average().coerceIn(0.025, 0.12)
            val legDepth = legs.map { it.depth * it.scale }.average().coerceIn(0.025, 0.12)
            val railDepth = (maxZ - minZ + legDepth * 0.9).coerceIn(0.08, seat.depth * seat.scale * 1.15)
            val centerZ = (minZ + maxZ) * 0.5
            val specs = listOf("SideRailLeft" to minX, "SideRailRight" to maxX)
            for ((name, x) in specs) {
                if (name.lowercase() in existingNames) continue
                val action = JSONObject()
                    .put("type", "procedural_mesh")
                    .put("shape", "box")
                    .put("width", legWidth)
                    .put("height", railHeight)
                    .put("depth", railDepth)
                    .put("name", name)
                    .put("assembly_id", assemblyId)
                    .put("x", x)
                    .put("y", centerY)
                    .put("z", centerZ)
                    .put("material", seat.action.optString("material").ifBlank { "wood" })
                actions.put(action)
                added++
            }
            if (added > addedBeforeAssembly) completed++
        }
        return Result(added, completed)
    }

    private fun readPart(action: JSONObject): Part? {
        val width = action.optDouble("width", Double.NaN)
        val height = action.optDouble("height", Double.NaN)
        val depth = action.optDouble("depth", Double.NaN)
        val x = action.optDouble("x", 0.0)
        val y = action.optDouble("y", 0.0)
        val z = action.optDouble("z", 0.0)
        val scale = action.optDouble("scale", 1.0)
        if (listOf(width, height, depth, x, y, z, scale).any { !it.isFinite() } ||
            min(width, min(height, depth)) <= 0.0 || scale <= 0.0) return null
        return Part(action, action.optString("name").trim().lowercase(),
            x, y, z, width, height, depth, scale)
    }

    private fun worldCenter(part: Part) = doubleArrayOf(part.x, part.y, part.z)
    private fun rotation(action: JSONObject, key: String) = action.optDouble(key, 0.0)
}
