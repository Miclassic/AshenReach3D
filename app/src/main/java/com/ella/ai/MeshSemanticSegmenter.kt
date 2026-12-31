package com.ella.ai

/** Splits the original imported GLB triangles using P3-SAM's face-aligned semantic labels. */
internal object MeshSemanticSegmenter {
    data class Segment(val id: Int, val mesh: MeshData, val triangleCount: Int, val centroid: List<Float>)

    private fun triVertex(mesh: MeshData, triangle: Int, corner: Int): DoubleArray {
        val offset = mesh.indices[triangle * 3 + corner] * 3
        return doubleArrayOf(mesh.positions[offset].toDouble(), mesh.positions[offset + 1].toDouble(), mesh.positions[offset + 2].toDouble())
    }

    private data class Accumulator(
        val positions: MutableList<Float> = mutableListOf(),
        val normals: MutableList<Float> = mutableListOf(),
        val uvs: MutableList<Float> = mutableListOf(),
        val indices: MutableList<Int> = mutableListOf(),
        val sourceVertices: MutableMap<Int, Int> = mutableMapOf(),
        var cx: Double = 0.0, var cy: Double = 0.0, var cz: Double = 0.0,
        var centroidSamples: Int = 0
    )

    fun split(parts: List<GlbImporter.Part>, faceIds: IntArray): List<Segment> {
        require(parts.isNotEmpty()) { "GLB не содержит геометрии для сегментации." }
        val totalTriangles = parts.sumOf { it.mesh.triangleCount }
        require(faceIds.size == totalTriangles) {
            "P3-SAM разметил " + faceIds.size + " граней, а импортёр GLB видит " + totalTriangles +
                ". Порядок/число граней не совпадает; безопасное разделение остановлено."
        }
        val validIds = faceIds.filter { it >= 0 }.toSet()
        require(validIds.isNotEmpty()) { "P3-SAM не вернул ни одной размеченной части." }
        require(validIds.size <= 256) { "P3-SAM выделил " + validIds.size + " частей; лимит Ella Studio — 256 объектов." }
        val labelCenters = validIds.associateWith { doubleArrayOf(0.0, 0.0, 0.0, 0.0) }.toMutableMap()
        var centerFace = 0
        parts.forEach { part ->
            val mesh = part.mesh
            for (triangle in 0 until mesh.triangleCount) {
                val label = faceIds[centerFace++]
                if (label < 0) continue
                val tri = mesh.indices.subList(triangle * 3, triangle * 3 + 3)
                val a = tri[0] * 3; val b = tri[1] * 3; val c = tri[2] * 3
                val center = labelCenters.getValue(label)
                center[0] += (mesh.positions[a] + mesh.positions[b] + mesh.positions[c]) / 3.0
                center[1] += (mesh.positions[a + 1] + mesh.positions[b + 1] + mesh.positions[c + 1]) / 3.0
                center[2] += (mesh.positions[a + 2] + mesh.positions[b + 2] + mesh.positions[c + 2]) / 3.0
                center[3] += 1.0
            }
        }
        labelCenters.values.forEach { center ->
            if (center[3] > 0.0) for (axis in 0..2) center[axis] /= center[3]
        }
        val accumulators = validIds.sorted().associateWith { Accumulator() }.toMutableMap()
        var globalFace = 0
        var globalVertexOffset = 0
        parts.forEach { part ->
            val mesh = part.mesh
            val computedNormals = if (mesh.normals.size == mesh.positions.size) mesh.normals
                else ProceduralMeshFactory.withComputedNormals(mesh, smooth = true).normals
            for (triangle in 0 until mesh.triangleCount) {
                val originalLabel = faceIds[globalFace++]
                val label = if (originalLabel >= 0) originalLabel else {
                    val a = triVertex(mesh, triangle, 0)
                    val b = triVertex(mesh, triangle, 1)
                    val c = triVertex(mesh, triangle, 2)
                    val x = (a[0] + b[0] + c[0]) / 3.0
                    val y = (a[1] + b[1] + c[1]) / 3.0
                    val z = (a[2] + b[2] + c[2]) / 3.0
                    labelCenters.minBy { (_, center) ->
                        val dx = x - center[0]; val dy = y - center[1]; val dz = z - center[2]
                        dx * dx + dy * dy + dz * dz
                    }.key
                }
                val accumulator = accumulators[label] ?: continue
                val tri = mesh.indices.subList(triangle * 3, triangle * 3 + 3)
                for (sourceIndex in tri) {
                    val sourceKey = globalVertexOffset + sourceIndex
                    val targetIndex = accumulator.sourceVertices.getOrPut(sourceKey) {
                        val target = accumulator.positions.size / 3
                        val p = sourceIndex * 3
                        accumulator.positions.add(mesh.positions[p])
                        accumulator.positions.add(mesh.positions[p + 1])
                        accumulator.positions.add(mesh.positions[p + 2])
                        accumulator.normals.add(computedNormals[p])
                        accumulator.normals.add(computedNormals[p + 1])
                        accumulator.normals.add(computedNormals[p + 2])
                        if (mesh.uvs.size == mesh.vertexCount * 2) {
                            accumulator.uvs.add(mesh.uvs[sourceIndex * 2])
                            accumulator.uvs.add(mesh.uvs[sourceIndex * 2 + 1])
                        }
                        target
                    }
                    accumulator.indices.add(targetIndex)
                }
                val a = tri[0] * 3; val b = tri[1] * 3; val c = tri[2] * 3
                accumulator.cx += (mesh.positions[a] + mesh.positions[b] + mesh.positions[c]) / 3.0
                accumulator.cy += (mesh.positions[a + 1] + mesh.positions[b + 1] + mesh.positions[c + 1]) / 3.0
                accumulator.cz += (mesh.positions[a + 2] + mesh.positions[b + 2] + mesh.positions[c + 2]) / 3.0
                accumulator.centroidSamples++
            }
            globalVertexOffset += mesh.vertexCount
        }
        val result = accumulators.mapNotNull { (id, acc) ->
            if (acc.indices.isEmpty()) return@mapNotNull null
            val mesh = MeshData(name = "P3-SAM part " + id, positions = acc.positions,
                indices = acc.indices, normals = acc.normals, uvs = acc.uvs)
            val errors = mesh.validate()
            require(errors.isEmpty()) { "Сегмент " + id + " повреждён: " + errors.take(3).joinToString("; ") }
            Segment(id, mesh, mesh.triangleCount, listOf(
                (acc.cx / acc.centroidSamples).toFloat(),
                (acc.cy / acc.centroidSamples).toFloat(),
                (acc.cz / acc.centroidSamples).toFloat()
            ))
        }.sortedBy { it.id }
        require(result.isNotEmpty()) { "После проверки P3-SAM не осталось пригодных сегментов." }
        return result
    }
}