package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

/**
 * Closes only small, face-to-face gaps between parts of the same generated assembly.
 * Bounds are computed from the real procedural mesh vertices after the same XYZ rotation
 * order used by the native renderer. Independent assemblies are never considered.
 */
internal object AssemblyJointResolver {
    private data class Bounds(
        val min: FloatArray,
        val max: FloatArray
    ) {
        val size: FloatArray get() = FloatArray(3) { max[it] - min[it] }
        val center: FloatArray get() = FloatArray(3) { (max[it] + min[it]) * 0.5f }
    }

    private data class Part(val index: Int, val action: JSONObject, val mesh: MeshData, val assembly: String)

    fun resolve(actions: JSONArray, meshes: Map<Int, MeshData>): Int {
        val parts = meshes.entries.mapNotNull { (index, mesh) ->
            val action = actions.optJSONObject(index) ?: return@mapNotNull null
            val assembly = action.optString("assembly_id").trim()
            if (assembly.isBlank() || mesh.positions.size < 9) null
            else Part(index, action, mesh, assembly)
        }
        var corrections = 0
        val moved = mutableMapOf<Int, FloatArray>()
        // Two passes allow a connected chain of parts to settle without unbounded drift.
        repeat(2) {
            for (i in parts.indices) for (j in i + 1 until parts.size) {
                val a = parts[i]
                val b = parts[j]
                if (a.assembly != b.assembly) continue
                val ba = bounds(a) ?: continue
                val bb = bounds(b) ?: continue
                val axes = findJointAxes(ba, bb) ?: continue
                for (axis in axes) {
                    val signedGap = max(ba.min[axis], bb.min[axis]) - min(ba.max[axis], bb.max[axis])
                    // Do not keep pushing a pair once the intended overlap has been created.
                    if (signedGap < -0.0005f) continue
                    val minThickness = min(ba.size[axis], bb.size[axis]).coerceAtLeast(0.001f)
                    val desiredOverlap = (minThickness * 0.025f).coerceIn(0.0015f, 0.012f)
                    val shift = (max(0f, signedGap) + desiredOverlap) * 0.5f
                    if (shift <= 0.0005f) continue
                    val ca = ba.center[axis]
                    val cb = bb.center[axis]
                    val direction = if (ca <= cb) 1f else -1f
                    // Move the two parts toward each other on every contact axis.
                    val deltaA = direction * shift
                    val deltaB = -direction * shift
                    if (abs((moved[a.index]?.get(axis) ?: 0f) + deltaA) > 0.035f ||
                        abs((moved[b.index]?.get(axis) ?: 0f) + deltaB) > 0.035f) continue
                    move(a, axis, deltaA, moved)
                    move(b, axis, deltaB, moved)
                    corrections++
                }
            }
        }
        return corrections
    }

    private fun findJointAxes(a: Bounds, b: Bounds): IntArray? {
        val gaps = FloatArray(3) { axis ->
            max(0f, max(a.min[axis], b.min[axis]) - min(a.max[axis], b.max[axis]))
        }
        val faceCandidates = (0..2).filter { axis ->
            val other = (0..2).filter { it != axis }
            val overlap1 = min(a.max[other[0]], b.max[other[0]]) - max(a.min[other[0]], b.min[other[0]])
            val overlap2 = min(a.max[other[1]], b.max[other[1]]) - max(a.min[other[1]], b.min[other[1]])
            val required1 = min(a.size[other[0]], b.size[other[0]]) * 0.35f
            val required2 = min(a.size[other[1]], b.size[other[1]]) * 0.35f
            val threshold = (min(a.size[axis], b.size[axis]) * 0.18f).coerceIn(0.008f, 0.055f)
            overlap1 >= required1 && overlap2 >= required2 && gaps[axis] <= threshold
        }
        // First prefer a conventional face-to-face joint with overlap in two dimensions.
        val faceAxis = faceCandidates.maxByOrNull { axis ->
            val halfSum = (a.size[axis] + b.size[axis]) * 0.5f
            if (halfSum <= 1e-6f) 0f else abs(a.center[axis] - b.center[axis]) / halfSum
        }
        if (faceAxis != null) return intArrayOf(faceAxis)

        // Some real assemblies meet only along an edge: two axes are tangent while
        // the third has a meaningful shared span (e.g. a chair back touching a seat
        // at its rear upper edge). Resolve both small gaps together.
        val edgeCandidates = (0..2).mapNotNull { sharedAxis ->
            val contactAxes = (0..2).filter { it != sharedAxis }
            val overlap = min(a.max[sharedAxis], b.max[sharedAxis]) -
                max(a.min[sharedAxis], b.min[sharedAxis])
            val required = min(a.size[sharedAxis], b.size[sharedAxis]) * 0.35f
            val closeOnBoth = contactAxes.all { axis ->
                val threshold = (min(a.size[axis], b.size[axis]) * 0.18f).coerceIn(0.008f, 0.055f)
                gaps[axis] <= threshold
            }
            if (overlap >= required && closeOnBoth) contactAxes.toIntArray() else null
        }
        return edgeCandidates.firstOrNull()
    }

    private fun bounds(part: Part): Bounds? {
        val p = part.mesh.positions
        if (p.size < 3 || p.size % 3 != 0) return null
        val scale = part.action.optDouble("scale", 1.0).toFloat().coerceIn(0.1f, 4f)
        val rx = part.action.optDouble("rotation_x", 0.0).toFloat()
        val ry = part.action.optDouble("rotation_y", 0.0).toFloat()
        val rz = part.action.optDouble("rotation_z", 0.0).toFloat()
        val cx = cos(rx); val sx = sin(rx)
        val cy = cos(ry); val sy = sin(ry)
        val cz = cos(rz); val sz = sin(rz)
        val origin = floatArrayOf(
            part.action.optDouble("x", 0.0).toFloat(),
            part.action.optDouble("y", 0.0).toFloat(),
            part.action.optDouble("z", 0.0).toFloat()
        )
        val min = floatArrayOf(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
        val max = floatArrayOf(Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY)
        var i = 0
        while (i < p.size) {
            val px = p[i] * scale; val py = p[i + 1] * scale; val pz = p[i + 2] * scale
            val y1 = py * cx - pz * sx
            val z1 = py * sx + pz * cx
            val x2 = px * cy + z1 * sy
            val z2 = -px * sy + z1 * cy
            val x = x2 * cz - y1 * sz + origin[0]
            val y = x2 * sz + y1 * cz + origin[1]
            val z = z2 + origin[2]
            val v = floatArrayOf(x, y, z)
            for (axis in 0..2) {
                min[axis] = minOf(min[axis], v[axis])
                max[axis] = maxOf(max[axis], v[axis])
            }
            i += 3
        }
        return if ((0..2).all { min[it].isFinite() && max[it].isFinite() }) Bounds(min, max) else null
    }

    private fun move(part: Part, axis: Int, delta: Float, moved: MutableMap<Int, FloatArray>) {
        val key = listOf("x", "y", "z")[axis]
        part.action.put(key, part.action.optDouble(key, 0.0) + delta.toDouble())
        val total = moved.getOrPut(part.index) { FloatArray(3) }
        total[axis] += delta
    }
}
