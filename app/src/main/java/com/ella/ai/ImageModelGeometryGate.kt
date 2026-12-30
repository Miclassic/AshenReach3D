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
        val reason: String
    )

    fun assess(meshes: List<MeshData>): Assessment {
        val valid = meshes.filter { it.validate().isEmpty() }
        val totalTriangles = valid.sumOf { it.triangleCount }
        val detailed = valid.count { it.triangleCount >= MIN_DETAILED_MESH_TRIANGLES }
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
        if (detailed < MIN_DETAILED_MESH_COUNT) reasons += "только $detailed детализированных частей; требуется минимум $MIN_DETAILED_MESH_COUNT"
        if (!boundsValid) reasons += "обнаружена плоская или вырожденная геометрия"
        return Assessment(
            accepted = reasons.isEmpty(),
            meshCount = valid.size,
            totalTriangles = totalTriangles,
            detailedMeshCount = detailed,
            reason = if (reasons.isEmpty()) "структурный порог пройден: ${valid.size} мешей, $totalTriangles треугольников, детализированных частей: $detailed" else reasons.joinToString("; ")
        )
    }

    private const val MIN_MESH_COUNT = 6
    private const val MIN_TOTAL_TRIANGLES = 600
    private const val MIN_DETAILED_MESH_COUNT = 4
    private const val MIN_DETAILED_MESH_TRIANGLES = 96
}
