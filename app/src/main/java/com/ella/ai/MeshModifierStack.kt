package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

/**
 * Deterministic, shape-independent deformation modifiers.
 * Modifiers operate on the generated mesh in order and preserve its topology,
 * UVs and material-facing vertex layout.
 */
object MeshModifierStack {
    fun apply(source: MeshData, modifiers: JSONArray?): MeshData {
        if (modifiers == null || modifiers.length() == 0) return source
        require(modifiers.length() <= 8) { "A modifier stack may contain at most 8 operations" }
        var mesh = source
        for (index in 0 until modifiers.length()) {
            val modifier = modifiers.optJSONObject(index)
                ?: error("Modifier $index must be an object")
            mesh = when (modifier.optString("type").lowercase()) {
                "taper" -> taper(
                    mesh,
                    modifier.optDouble("amount", 0.25).toFloat(),
                    modifier.optString("axis", "y")
                )
                "twist" -> twist(
                    mesh,
                    modifier.optDouble("degrees", 30.0).toFloat(),
                    modifier.optString("axis", "y")
                )
                "bend" -> bend(
                    mesh,
                    modifier.optDouble("degrees", 25.0).toFloat(),
                    modifier.optString("axis", "y")
                )
                else -> error("Unsupported mesh modifier: ${modifier.optString("type")}")
            }
        }
        return mesh
    }

    /** Tapers the two axes perpendicular to the selected axis, centred on the mesh bounds. */
    fun taper(mesh: MeshData, amount: Float, axis: String = "y"): MeshData {
        require(amount.isFinite() && amount in -0.9f..3f) { "Taper amount must be between -0.9 and 3" }
        val a = axisIndex(axis)
        val bounds = bounds(mesh)
        val centre = bounds.first.indices.map { (bounds.first[it] + bounds.second[it]) * 0.5f }
        val extent = bounds.first.indices.map { (bounds.second[it] - bounds.first[it]).coerceAtLeast(1e-6f) }
        val positions = mesh.positions.chunked(3).flatMap { v ->
            val t = ((v[a] - bounds.first[a]) / extent[a]).coerceIn(0f, 1f) - 0.5f
            val factor = (1f + amount * t).coerceAtLeast(0.05f)
            (0..2).map { component ->
                if (component == a) v[component] else centre[component] + (v[component] - centre[component]) * factor
            }
        }
        return recalculate(mesh, positions)
    }

    /** Twists the cross-section progressively along the selected axis. */
    fun twist(mesh: MeshData, degrees: Float, axis: String = "y"): MeshData {
        require(degrees.isFinite() && abs(degrees) <= 1440f) { "Twist must be within ±1440 degrees" }
        val a = axisIndex(axis)
        val (min, max) = bounds(mesh)
        val centre = min.indices.map { (min[it] + max[it]) * 0.5f }
        val extent = (max[a] - min[a]).coerceAtLeast(1e-6f)
        val positions = mesh.positions.chunked(3).flatMap { v ->
            val angle = Math.toRadians((degrees * ((v[a] - min[a]) / extent - 0.5f)).toDouble()).toFloat()
            val c = cos(angle); val s = sin(angle)
            val p = v.toMutableList()
            val (u, w) = when (a) { 0 -> 1 to 2; 1 -> 0 to 2; else -> 0 to 1 }
            val du = v[u] - centre[u]; val dw = v[w] - centre[w]
            p[u] = centre[u] + du * c - dw * s
            p[w] = centre[w] + du * s + dw * c
            p
        }
        return recalculate(mesh, positions)
    }

    /** Curves a mesh around the selected longitudinal axis without changing topology. */
    fun bend(mesh: MeshData, degrees: Float, axis: String = "y"): MeshData {
        require(degrees.isFinite() && abs(degrees) <= 150f) { "Bend must be within ±150 degrees" }
        val a = axisIndex(axis)
        val (min, max) = bounds(mesh)
        val centre = min.indices.map { (min[it] + max[it]) * 0.5f }
        val length = (max[a] - min[a]).coerceAtLeast(1e-6f)
        val angleTotal = Math.toRadians(degrees.toDouble()).toFloat()
        if (abs(angleTotal) < 1e-6f) return mesh
        val radius = length / angleTotal
        val (u, w) = when (a) { 0 -> 1 to 2; 1 -> 0 to 2; else -> 0 to 1 }
        val positions = mesh.positions.chunked(3).flatMap { v ->
            val t = (v[a] - centre[a]) / length
            val angle = t * angleTotal
            val along = t * length
            val radial = radius + v[w] - centre[w]
            val p = v.toMutableList()
            p[a] = centre[a] + radius * sin(angle) + (v[w] - centre[w]) * sin(angle)
            p[w] = centre[w] + radial * cos(angle) - radius
            p[u] = v[u]
            p
        }
        return recalculate(mesh, positions)
    }

    private fun recalculate(mesh: MeshData, positions: List<Float>): MeshData {
        require(positions.all { it.isFinite() }) { "Modifier produced non-finite vertex coordinates" }
        val changed = mesh.copy(positions = positions, normals = emptyList())
        val withNormals = ProceduralMeshFactory.withComputedNormals(changed, smooth = true)
        val errors = withNormals.validate()
        require(errors.isEmpty()) { errors.joinToString("; ") }
        return withNormals
    }

    private fun axisIndex(axis: String): Int = when (axis.lowercase()) {
        "x" -> 0
        "y" -> 1
        "z" -> 2
        else -> error("Modifier axis must be x, y or z")
    }

    private fun bounds(mesh: MeshData): Pair<List<Float>, List<Float>> {
        require(mesh.validate().isEmpty()) { mesh.validate().joinToString("; ") }
        val vertices = mesh.positions.chunked(3)
        return (0..2).map { axis -> vertices.minOf { it[axis] } } to
            (0..2).map { axis -> vertices.maxOf { it[axis] } }
    }
}
