package com.ella.ai

/**
 * Splits imported geometry into bounded pieces accepted by the current JNI/Vulkan upload path.
 * Each chunk has at most 65,536 vertices and 600,000 indices (200,000 triangles).
 */
internal object MeshChunker {
    const val MAX_VERTICES = 65_536
    const val MAX_INDICES = 600_000

    fun split(mesh: MeshData, maxVertices: Int = MAX_VERTICES, maxIndices: Int = MAX_INDICES): List<MeshData> {
        require(maxVertices in 3..MAX_VERTICES) { "maxVertices must be in 3..$MAX_VERTICES" }
        require(maxIndices in 3..MAX_INDICES && maxIndices % 3 == 0) {
            "maxIndices must be a triangle-aligned value in 3..$MAX_INDICES"
        }
        require(mesh.indices.size % 3 == 0) { "Mesh indices must contain complete triangles" }
        if (mesh.vertexCount <= maxVertices && mesh.indices.size <= maxIndices) return listOf(mesh)

        val chunks = mutableListOf<MeshData>()
        var positions = ArrayList<Float>()
        var normals = ArrayList<Float>()
        var uvs = ArrayList<Float>()
        var indices = ArrayList<Int>()
        var materialSlots = ArrayList<Int>()
        var remap = HashMap<Int, Int>()

        fun flush() {
            if (indices.isEmpty()) return
            val chunkIndex = chunks.size + 1
            chunks.add(MeshData(
                name = (mesh.name + " · фрагмент " + chunkIndex).take(80),
                positions = positions,
                indices = indices,
                normals = normals,
                uvs = uvs,
                triangleMaterialSlots = materialSlots
            ))
            positions = ArrayList()
            normals = ArrayList()
            uvs = ArrayList()
            indices = ArrayList()
            materialSlots = ArrayList()
            remap = HashMap()
        }

        fun addVertex(source: Int): Int {
            val existing = remap[source]
            if (existing != null) return existing
            val target = positions.size / 3
            val p = source * 3
            positions.add(mesh.positions[p])
            positions.add(mesh.positions[p + 1])
            positions.add(mesh.positions[p + 2])
            if (mesh.normals.size == mesh.positions.size) {
                normals.add(mesh.normals[p])
                normals.add(mesh.normals[p + 1])
                normals.add(mesh.normals[p + 2])
            }
            if (mesh.uvs.size == mesh.vertexCount * 2) {
                uvs.add(mesh.uvs[source * 2])
                uvs.add(mesh.uvs[source * 2 + 1])
            }
            remap[source] = target
            return target
        }

        for (triangle in 0 until mesh.triangleCount) {
            val base = triangle * 3
            val a = mesh.indices[base]
            val b = mesh.indices[base + 1]
            val c = mesh.indices[base + 2]
            var missing = 0
            if (!remap.containsKey(a)) missing++
            if (b != a && !remap.containsKey(b)) missing++
            if (c != a && c != b && !remap.containsKey(c)) missing++
            if (indices.size + 3 > maxIndices || remap.size + missing > maxVertices) flush()

            indices.add(addVertex(a))
            indices.add(addVertex(b))
            indices.add(addVertex(c))
            if (mesh.triangleMaterialSlots.isNotEmpty()) materialSlots.add(mesh.triangleMaterialSlots[triangle])
        }
        flush()
        require(chunks.isNotEmpty()) { "Mesh chunking produced no geometry" }
        require(chunks.all { it.vertexCount <= maxVertices && it.indices.size <= maxIndices }) {
            "Mesh chunking exceeded a native upload limit"
        }
        return chunks
    }
}
