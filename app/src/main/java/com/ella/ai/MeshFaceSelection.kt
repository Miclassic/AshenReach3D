package com.ella.ai

/**
 * Extracts painted/picked triangle faces into a new independent mesh while
 * preserving all per-vertex attributes and per-triangle material slots.
 */
internal object MeshFaceSelection {
    data class Result(val selected: MeshData, val remaining: MeshData?)

    fun extract(mesh: MeshData, selectedTriangleIndices: Set<Int>): Result {
        val materialCount = maxOf(
            1,
            (mesh.triangleMaterialSlots.maxOrNull() ?: -1) + 1,
            (mesh.submeshes.maxOfOrNull { it.materialSlot } ?: -1) + 1
        )
        require(mesh.validate(materialCount).isEmpty()) { "Cannot split an invalid mesh" }
        require(selectedTriangleIndices.isNotEmpty()) { "No surface faces selected" }
        require(selectedTriangleIndices.all { it in 0 until mesh.triangleCount }) {
            "A selected face is outside the mesh"
        }

        fun build(triangleIds: List<Int>, suffix: String): MeshData? {
            if (triangleIds.isEmpty()) return null
            val remap = LinkedHashMap<Int, Int>()
            val positions = ArrayList<Float>()
            val normals = if (mesh.normals.isNotEmpty()) ArrayList<Float>() else null
            val uvs = if (mesh.uvs.isNotEmpty()) ArrayList<Float>() else null
            val indices = ArrayList<Int>(triangleIds.size * 3)
            val slots = if (mesh.triangleMaterialSlots.isNotEmpty()) ArrayList<Int>(triangleIds.size) else null
            for (triangleId in triangleIds) {
                val offset = triangleId * 3
                for (corner in 0..2) {
                    val source = mesh.indices[offset + corner]
                    val target = remap.getOrPut(source) {
                        val next = remap.size
                        for (axis in 0..2) positions.add(mesh.positions[source * 3 + axis])
                        normals?.let { values -> for (axis in 0..2) values.add(mesh.normals[source * 3 + axis]) }
                        uvs?.let { values -> for (axis in 0..1) values.add(mesh.uvs[source * 2 + axis]) }
                        next
                    }
                    indices.add(target)
                }
                slots?.add(mesh.triangleMaterialSlots[triangleId])
            }
            return MeshData(
                id = java.util.UUID.randomUUID().toString(),
                name = (mesh.name + suffix).take(80),
                positions = positions,
                indices = indices,
                normals = normals ?: emptyList(),
                uvs = uvs ?: emptyList(),
                triangleMaterialSlots = slots ?: emptyList()
            )
        }

        val selected = selectedTriangleIndices.sorted()
        val remaining = (0 until mesh.triangleCount).filterNot { it in selectedTriangleIndices }
        return Result(
            selected = requireNotNull(build(selected, " · отделённая поверхность")),
            remaining = build(remaining, " · исходная часть")
        )
    }
}
