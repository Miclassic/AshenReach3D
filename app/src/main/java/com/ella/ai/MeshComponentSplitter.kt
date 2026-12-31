package com.ella.ai

/**
 * Splits genuinely disconnected surface islands. Vertices duplicated by GLB
 * exporters at UV/normal seams are welded for connectivity only; render data
 * remains untouched. Excessive tiny islands fall back to the original mesh.
 */
internal object MeshComponentSplitter {
    fun split(mesh: MeshData, maxComponents: Int = 256): List<MeshData> {
        require(mesh.validate().isEmpty()) { "Cannot split an invalid mesh" }
        require(maxComponents in 1..256)
        val vertexCount = mesh.vertexCount
        if (vertexCount == 0) return listOf(mesh)

        val min = FloatArray(3) { Float.POSITIVE_INFINITY }
        val max = FloatArray(3) { Float.NEGATIVE_INFINITY }
        for (i in 0 until vertexCount) for (axis in 0..2) {
            val value = mesh.positions[i * 3 + axis]
            min[axis] = minOf(min[axis], value)
            max[axis] = maxOf(max[axis], value)
        }
        val dx = max[0] - min[0]; val dy = max[1] - min[1]; val dz = max[2] - min[2]
        val epsilon = maxOf(1e-7f, kotlin.math.sqrt(dx * dx + dy * dy + dz * dz) * 1e-6f)
        data class PositionKey(val x: Long, val y: Long, val z: Long)
        fun key(index: Int): PositionKey {
            val offset = index * 3
            return PositionKey(
                kotlin.math.round(mesh.positions[offset] / epsilon).toLong(),
                kotlin.math.round(mesh.positions[offset + 1] / epsilon).toLong(),
                kotlin.math.round(mesh.positions[offset + 2] / epsilon).toLong()
            )
        }

        val parent = IntArray(vertexCount) { it }
        val rank = ByteArray(vertexCount)
        fun find(start: Int): Int {
            var root = start
            while (parent[root] != root) root = parent[root]
            var current = start
            while (parent[current] != current) {
                val next = parent[current]
                parent[current] = root
                current = next
            }
            return root
        }
        fun union(a: Int, b: Int) {
            var ra = find(a); var rb = find(b)
            if (ra == rb) return
            if (rank[ra] < rank[rb]) { val swap = ra; ra = rb; rb = swap }
            parent[rb] = ra
            if (rank[ra] == rank[rb]) rank[ra] = (rank[ra] + 1).toByte()
        }

        // Join coincident positions first to bridge exporter-created seams.
        val firstAtPosition = HashMap<PositionKey, Int>()
        for (vertex in 0 until vertexCount) {
            val positionKey = key(vertex)
            val first = firstAtPosition[positionKey]
            if (first == null) firstAtPosition[positionKey] = vertex else union(first, vertex)
        }
        for (i in mesh.indices.indices step 3) {
            val a = mesh.indices[i]; val b = mesh.indices[i + 1]; val c = mesh.indices[i + 2]
            union(a, b); union(a, c)
        }

        val componentTriangles = LinkedHashMap<Int, MutableList<Int>>()
        for (i in mesh.indices.indices step 3) {
            val root = find(mesh.indices[i])
            componentTriangles.getOrPut(root) { mutableListOf() }.add(i)
            if (componentTriangles.size > maxComponents) return listOf(mesh)
        }
        if (componentTriangles.size <= 1) return listOf(mesh)

        return componentTriangles.values.mapIndexed { componentIndex, triangleOffsets ->
            val remap = LinkedHashMap<Int, Int>()
            val positions = ArrayList<Float>()
            val normals = if (mesh.normals.isNotEmpty()) ArrayList<Float>() else null
            val uvs = if (mesh.uvs.isNotEmpty()) ArrayList<Float>() else null
            val indices = ArrayList<Int>(triangleOffsets.size * 3)
            for (offset in triangleOffsets) for (corner in 0..2) {
                val sourceIndex = mesh.indices[offset + corner]
                val targetIndex = remap.getOrPut(sourceIndex) {
                    val next = remap.size
                    for (axis in 0..2) positions.add(mesh.positions[sourceIndex * 3 + axis])
                    normals?.let { values -> for (axis in 0..2) values.add(mesh.normals[sourceIndex * 3 + axis]) }
                    uvs?.let { values -> for (axis in 0..1) values.add(mesh.uvs[sourceIndex * 2 + axis]) }
                    next
                }
                indices.add(targetIndex)
            }
            MeshData(
                name = (mesh.name + " · фрагмент " + (componentIndex + 1)).take(80),
                positions = positions,
                indices = indices,
                normals = normals ?: emptyList(),
                uvs = uvs ?: emptyList()
            )
        }
    }
}
