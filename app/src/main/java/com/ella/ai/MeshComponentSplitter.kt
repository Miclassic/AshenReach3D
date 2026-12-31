package com.ella.ai

/**
 * Splits a triangle mesh into topologically disconnected islands.
 *
 * Connectivity is defined by shared vertex indices. This deliberately does not
 * guess semantic body regions on a continuous sculpt: those require an explicit
 * face/brush selection workflow rather than arbitrary geometric cuts.
 */
internal object MeshComponentSplitter {
    fun split(mesh: MeshData, maxComponents: Int = 256): List<MeshData> {
        require(mesh.validate().isEmpty()) { "Cannot split an invalid mesh" }
        require(maxComponents in 1..256)
        val vertexCount = mesh.vertexCount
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
            var ra = find(a)
            var rb = find(b)
            if (ra == rb) return
            if (rank[ra] < rank[rb]) { val swap = ra; ra = rb; rb = swap }
            parent[rb] = ra
            if (rank[ra] == rank[rb]) rank[ra] = (rank[ra] + 1).toByte()
        }

        for (i in mesh.indices.indices step 3) {
            val a = mesh.indices[i]
            val b = mesh.indices[i + 1]
            val c = mesh.indices[i + 2]
            union(a, b)
            union(a, c)
        }

        val componentTriangles = LinkedHashMap<Int, MutableList<Int>>()
        for (i in mesh.indices.indices step 3) {
            val root = find(mesh.indices[i])
            componentTriangles.getOrPut(root) { mutableListOf() }.add(i)
        }
        if (componentTriangles.size <= 1) return listOf(mesh)
        require(componentTriangles.size <= maxComponents) {
            "Mesh contains more than $maxComponents disconnected components"
        }

        return componentTriangles.values.mapIndexed { componentIndex, triangleOffsets ->
            val remap = LinkedHashMap<Int, Int>()
            val positions = ArrayList<Float>()
            val normals = if (mesh.normals.isNotEmpty()) ArrayList<Float>() else null
            val uvs = if (mesh.uvs.isNotEmpty()) ArrayList<Float>() else null
            val indices = ArrayList<Int>(triangleOffsets.size)
            for (offset in triangleOffsets) {
                for (corner in 0..2) {
                    val sourceIndex = mesh.indices[offset + corner]
                    val targetIndex = remap.getOrPut(sourceIndex) {
                        val next = remap.size
                        for (axis in 0..2) positions.add(mesh.positions[sourceIndex * 3 + axis])
                        normals?.let { values ->
                            for (axis in 0..2) values.add(mesh.normals[sourceIndex * 3 + axis])
                        }
                        uvs?.let { values ->
                            for (axis in 0..1) values.add(mesh.uvs[sourceIndex * 2 + axis])
                        }
                        next
                    }
                    indices.add(targetIndex)
                }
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
