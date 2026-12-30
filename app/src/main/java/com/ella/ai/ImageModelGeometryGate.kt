package com.ella.ai

/**
 * Rejects photo-to-3D plans that technically produce meshes but are visibly only
 * low-poly placeholder blocks. This is a structural gate, not a substitute for
 * comparing a rendered viewport against the source photograph.
 */
object ImageModelGeometryGate {
    data class Assessment(
        val accepted: Boolean,
        val meshCount: Int,
        val totalTriangles: Int,
        val detailedMeshCount: Int,
        val curvedSurfaceRatio: Double,
        val reason: String
    )

    fun assess(meshes: List<MeshData>): Assessment {
        val valid = meshes.filter { it.validate().isEmpty() }
        val totalTriangles = valid.sumOf { it.triangleCount }
        val detailed = valid.count { mesh ->
            mesh.triangleCount >= MIN_DETAILED_MESH_TRIANGLES &&
                smoothNormalDirectionCount(mesh) >= MIN_SMOOTH_NORMAL_DIRECTIONS &&
                curvedSurfaceAreaRatio(mesh) >= MIN_CURVED_SURFACE_RATIO
        }
        val curvedSurfaceRatio = if (valid.isEmpty()) 0.0 else
            valid.map(::curvedSurfaceAreaRatio).average()
        val boundsValid = valid.all { mesh ->
            val p = mesh.positions
            if (p.size < 9) false else {
                var minX = Float.POSITIVE_INFINITY
                var minY = Float.POSITIVE_INFINITY
                var minZ = Float.POSITIVE_INFINITY
                var maxX = Float.NEGATIVE_INFINITY
                var maxY = Float.NEGATIVE_INFINITY
                var maxZ = Float.NEGATIVE_INFINITY
                var i = 0
                while (i + 2 < p.size) {
                    val x = p[i]; val y = p[i + 1]; val z = p[i + 2]
                    minX = minOf(minX, x); minY = minOf(minY, y); minZ = minOf(minZ, z)
                    maxX = maxOf(maxX, x); maxY = maxOf(maxY, y); maxZ = maxOf(maxZ, z)
                    i += 3
                }
                (maxX - minX) > 1e-4f && (maxY - minY) > 1e-4f && (maxZ - minZ) > 1e-4f
            }
        }
        val reasons = mutableListOf<String>()
        if (valid.size != meshes.size) reasons += "есть некорректные меши"
        if (valid.size < MIN_MESH_COUNT) reasons += "нужно не менее $MIN_MESH_COUNT корректных мешей (получено ${valid.size})"
        if (totalTriangles < MIN_TOTAL_TRIANGLES) reasons += "недостаточная детализация: $totalTriangles треугольников, требуется минимум $MIN_TOTAL_TRIANGLES"
        if (detailed < MIN_DETAILED_MESH_COUNT) reasons += "только $detailed действительно округлых детализированных частей; требуется минимум $MIN_DETAILED_MESH_COUNT (плоские грани с небольшими фасками не засчитываются)"
        if (!boundsValid) reasons += "обнаружена плоская или вырожденная геометрия"
        return Assessment(
            accepted = reasons.isEmpty(),
            meshCount = valid.size,
            totalTriangles = totalTriangles,
            detailedMeshCount = detailed,
            curvedSurfaceRatio = curvedSurfaceRatio,
            reason = if (reasons.isEmpty()) "структурный порог пройден: ${valid.size} мешей, $totalTriangles треугольников, округлых детализированных частей: $detailed" else reasons.joinToString("; ")
        )
    }

    /**
     * A hard box can have hundreds of triangles due to tessellated planar faces.
     * Count distinct vertex-normal directions instead, so tessellation alone
     * cannot make a box look like a detailed organic surface.
     */
    /** Reject bevel-only normal variation when most of a mesh remains planar. */
    private fun curvedSurfaceAreaRatio(mesh: MeshData): Double {
        val p = mesh.positions
        val ids = mesh.indices
        var totalArea = 0.0
        var curvedArea = 0.0
        for (i in ids.indices step 3) {
            val a = ids[i] * 3
            val b = ids[i + 1] * 3
            val c = ids[i + 2] * 3
            val abx = p[b] - p[a]; val aby = p[b + 1] - p[a + 1]; val abz = p[b + 2] - p[a + 2]
            val acx = p[c] - p[a]; val acy = p[c + 1] - p[a + 1]; val acz = p[c + 2] - p[a + 2]
            val nx = aby * acz - abz * acy
            val ny = abz * acx - abx * acz
            val nz = abx * acy - aby * acx
            val magnitude = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz).toDouble()
            val area = magnitude * 0.5
            if (area <= 1e-12) continue
            totalArea += area
            val alignment = maxOf(kotlin.math.abs(nx), kotlin.math.abs(ny), kotlin.math.abs(nz)) / magnitude
            if (alignment < MAX_CURVED_FACE_AXIS_ALIGNMENT) curvedArea += area
        }
        return if (totalArea <= 1e-12) 0.0 else curvedArea / totalArea
    }

    private fun smoothNormalDirectionCount(mesh: MeshData): Int {
        if (mesh.normals.size != mesh.positions.size || mesh.normals.isEmpty()) return 0
        return mesh.normals.chunked(3).mapNotNull { normal ->
            val x = normal[0]; val y = normal[1]; val z = normal[2]
            val length = kotlin.math.sqrt(x * x + y * y + z * z)
            if (length <= 1e-6f) null else Triple(
                kotlin.math.round(x / length * 20f).toInt(),
                kotlin.math.round(y / length * 20f).toInt(),
                kotlin.math.round(z / length * 20f).toInt()
            )
        }.toSet().size
    }

    private const val MIN_MESH_COUNT = 6
    private const val MIN_TOTAL_TRIANGLES = 600
    private const val MIN_DETAILED_MESH_COUNT = 4
    private const val MIN_DETAILED_MESH_TRIANGLES = 96
    private const val MIN_SMOOTH_NORMAL_DIRECTIONS = 12
    private const val MIN_CURVED_SURFACE_RATIO = 0.35
    private const val MAX_CURVED_FACE_AXIS_ALIGNMENT = 0.92
}
