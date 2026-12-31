package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

/** Applies character-only proportions to semantic parts inside one procedural assembly. */
internal object CharacterProportionResolver {
    data class Report(val adjustedHeads: Int, val adjustedHands: Int, val messages: List<String>) {
        val changed: Boolean get() = adjustedHeads > 0 || adjustedHands > 0
    }
    private data class Part(val index: Int, val action: JSONObject, val mesh: MeshData, val role: String)
    private data class BoundsY(val min: Float, val max: Float) { val height: Float get() = max - min }
    private val headRoles = setOf("head", "head_mesh", "skull")
    private val bodyRoles = setOf(
        "torso", "chest", "abdomen", "pelvis", "hip", "neck",
        "shoulder", "upper_arm", "forearm", "arm", "left_arm", "right_arm",
        "thigh", "upper_leg", "shin", "lower_leg", "calf", "leg", "legs",
        "left_leg", "right_leg", "foot", "left_foot", "right_foot",
        "hand", "left_hand", "right_hand", "hand_left", "hand_right"
    )
    private val handRoles = setOf("hand", "left_hand", "right_hand", "hand_left", "hand_right", "left_palm", "right_palm", "palm")

    fun resolve(actions: JSONArray, meshes: MutableMap<Int, MeshData>): Report {
        val groups = linkedMapOf<String, MutableList<Part>>()
        for ((index, mesh) in meshes.toMap()) {
            val action = actions.optJSONObject(index) ?: continue
            if (action.optString("type") != "procedural_mesh") continue
            val assembly = action.optString("assembly_id").trim()
            if (assembly.isBlank()) continue
            val role = action.optString("semantic_role").ifBlank { action.optString("role") }
                .trim().lowercase().replace('-', '_').replace(' ', '_')
            groups.getOrPut(assembly) { mutableListOf() }.add(Part(index, action, mesh, role))
        }
        var adjustedHeads = 0
        var adjustedHands = 0
        val messages = mutableListOf<String>()
        for ((assembly, parts) in groups) {
            val config = parts.asSequence().mapNotNull { it.action.optJSONObject("art_direction") }
                .firstOrNull { it.optString("category") == "character" } ?: continue
            val profileJson = config.optJSONObject("profile")
                ?: error("Character assembly '$assembly' has no art_direction.profile")
            val profile = ArtDirectionProfile.resolve(
                profileJson.toString(), "character", config.optJSONObject("overrides") ?: JSONObject()
            )
            val heads = parts.filter { it.role in headRoles }
            val hands = parts.filter { it.role in handRoles }
            if (heads.isNotEmpty()) {
                val bodyBounds = unionBounds(parts.filter { it.role in bodyRoles }.mapNotNull { worldBoundsY(it) })
                val headBounds = unionBounds(heads.mapNotNull { worldBoundsY(it) })
                if (bodyBounds == null || headBounds == null || bodyBounds.height <= 1e-4f || headBounds.height <= 1e-4f) {
                    messages += assembly + ": пропорция головы пропущена — недостаточно геометрии корпуса/головы"
                } else {
                    val targetHeadHeight = bodyBounds.height / (profile.number("head_to_body") - 1f)
                    val factor = targetHeadHeight / headBounds.height
                    require(factor.isFinite() && factor in 0.05f..20f) {
                        "Character head proportion requires an unsafe scale factor: $factor"
                    }
                    if (abs(factor - 1f) > 1e-4f) {
                        heads.forEach { part -> meshes[part.index] = scaleUniform(part.mesh, factor) }
                        adjustedHeads += heads.size
                    }
                    messages += assembly + ": head_to_body=" + profile.number("head_to_body") +
                        " · масштаб головы=" + String.format(java.util.Locale.US, "%.4f", factor)
                }
            } else messages += assembly + ": semantic_role=head не найден — head_to_body не применён"

            val handScale = profile.number("hand_scale")
            if (hands.isNotEmpty() && abs(handScale - 1f) > 1e-4f) {
                hands.forEach { part -> meshes[part.index] = scaleUniform(part.mesh, handScale) }
                adjustedHands += hands.size
            }
            if (hands.isNotEmpty()) messages += assembly + ": hand_scale=" + handScale + " · кистей обработано=" + hands.size
            else messages += assembly + ": semantic_role=hand не найден — hand_scale не применён"
        }
        return Report(adjustedHeads, adjustedHands, messages)
    }

    private fun scaleUniform(mesh: MeshData, factor: Float): MeshData {
        require(factor.isFinite() && factor > 0f)
        val p = mesh.positions
        require(p.isNotEmpty() && p.size % 3 == 0)
        val center = FloatArray(3) { axis ->
            var min = Float.POSITIVE_INFINITY
            var max = Float.NEGATIVE_INFINITY
            var i = axis
            while (i < p.size) { min = minOf(min, p[i]); max = maxOf(max, p[i]); i += 3 }
            (min + max) * 0.5f
        }
        val scaled = p.indices.map { index ->
            val axis = index % 3
            center[axis] + (p[index] - center[axis]) * factor
        }
        return mesh.copy(positions = scaled)
    }

    private fun unionBounds(bounds: List<BoundsY>): BoundsY? =
        if (bounds.isEmpty()) null else BoundsY(bounds.minOf { it.min }, bounds.maxOf { it.max })

    private fun worldBoundsY(part: Part): BoundsY? {
        val p = part.mesh.positions
        if (p.isEmpty() || p.size % 3 != 0) return null
        val scale = part.action.optDouble("scale", 1.0).toFloat().coerceIn(0.1f, 4f)
        val rx = part.action.optDouble("rotation_x", 0.0).toFloat()
        val ry = part.action.optDouble("rotation_y", 0.0).toFloat()
        val rz = part.action.optDouble("rotation_z", 0.0).toFloat()
        val originY = part.action.optDouble("y", 0.0).toFloat()
        if (!listOf(rx, ry, rz, originY).all { it.isFinite() }) return null
        val cx = cos(rx); val sx = sin(rx)
        val cy = cos(ry); val sy = sin(ry)
        val cz = cos(rz); val sz = sin(rz)
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var i = 0
        while (i < p.size) {
            val px = p[i] * scale; val py = p[i + 1] * scale; val pz = p[i + 2] * scale
            val y1 = py * cx - pz * sx
            val z1 = py * sx + pz * cx
            val x2 = px * cy + z1 * sy
            val y = x2 * sz + y1 * cz + originY
            if (!y.isFinite()) return null
            minY = minOf(minY, y); maxY = maxOf(maxY, y)
            i += 3
        }
        return BoundsY(minY, maxY)
    }
}
