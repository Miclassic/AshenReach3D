package com.ella.ai

/**
 * Hand-built procedural presets for the first game: a planked metal raft on white air
 * pontoons, an industrial derrick tower with cross bracing and ladder, and a human figure
 * in light clothing. Parts are merged per material so each preset stays one draw batch.
 */
object GamePresets {
    data class Part(val mesh: MeshData, val offset: FloatArray, val rotation: FloatArray = floatArrayOf(0f, 0f, 0f))

    private fun rotate(v: FloatArray, r: FloatArray): FloatArray {
        val cx = kotlin.math.cos(r[0]); val sx = kotlin.math.sin(r[0])
        val cy = kotlin.math.cos(r[1]); val sy = kotlin.math.sin(r[1])
        val cz = kotlin.math.cos(r[2]); val sz = kotlin.math.sin(r[2])
        val y1 = v[1] * cx - v[2] * sx; val z1 = v[1] * sx + v[2] * cx
        val x2 = v[0] * cy + z1 * sy; val z2 = -v[0] * sy + z1 * cy
        return floatArrayOf(x2 * cz - y1 * sz, x2 * sz + y1 * cz, z2)
    }

    fun merge(name: String, parts: List<Part>): MeshData {
        val positions = mutableListOf<Float>()
        val indices = mutableListOf<Int>()
        val normals = mutableListOf<Float>()
        val uvs = mutableListOf<Float>()
        for (part in parts) {
            val base = positions.size / 3
            val mesh = part.mesh
            for (i in mesh.positions.indices step 3) {
                val p = rotate(floatArrayOf(mesh.positions[i], mesh.positions[i + 1], mesh.positions[i + 2]), part.rotation)
                positions.add(p[0] + part.offset[0]); positions.add(p[1] + part.offset[1]); positions.add(p[2] + part.offset[2])
            }
            mesh.indices.forEach { indices.add(it + base) }
            if (mesh.normals.size == mesh.positions.size) {
                for (i in mesh.normals.indices step 3) {
                    val n = rotate(floatArrayOf(mesh.normals[i], mesh.normals[i + 1], mesh.normals[i + 2]), part.rotation)
                    normals.add(n[0]); normals.add(n[1]); normals.add(n[2])
                }
            }
            if (mesh.uvs.size == mesh.positions.size / 3 * 2) uvs.addAll(mesh.uvs)
        }
        return MeshData(name = name, positions = positions, indices = indices, normals = normals, uvs = uvs)
    }

    private fun box(w: Float, h: Float, d: Float, bevel: Float = 0.02f) =
        ProceduralMeshFactory.roundedBox("part", w, h, d, bevel, 1)

    fun raftDeck(): MeshData {
        val parts = mutableListOf<Part>()
        for (i in 0 until 7) {
            parts.add(Part(box(2.2f, 0.06f, 0.19f), floatArrayOf(0f, 0f, -0.66f + i * 0.22f)))
        }
        parts.add(Part(box(0.14f, 0.12f, 1.6f), floatArrayOf(0.7f, -0.09f, 0f)))
        parts.add(Part(box(0.14f, 0.12f, 1.6f), floatArrayOf(-0.7f, -0.09f, 0f)))
        parts.add(Part(box(2.24f, 0.08f, 0.06f), floatArrayOf(0f, -0.02f, 0.82f)))
        parts.add(Part(box(2.24f, 0.08f, 0.06f), floatArrayOf(0f, -0.02f, -0.82f)))
        parts.add(Part(box(0.06f, 0.08f, 1.66f), floatArrayOf(1.12f, -0.02f, 0f)))
        parts.add(Part(box(0.06f, 0.08f, 1.66f), floatArrayOf(-1.12f, -0.02f, 0f)))
        return merge("Плот · дощатый настил", parts)
    }

    fun raftPontoons(): MeshData {
        val float = ProceduralMeshFactory.ellipsoid("pontoon", 0.24f, 0.24f, 0.78f, 14, 10)
        return merge("Плот · воздушные подушки", listOf(
            Part(float, floatArrayOf(0.95f, -0.30f, 0f)),
            Part(float, floatArrayOf(-0.95f, -0.30f, 0f)),
            Part(float, floatArrayOf(0f, -0.30f, 0.65f), floatArrayOf(0f, Math.PI.toFloat() / 2f, 0f)),
            Part(float, floatArrayOf(0f, -0.30f, -0.65f), floatArrayOf(0f, Math.PI.toFloat() / 2f, 0f))
        ))
    }

    fun towerMetal(): MeshData {
        val parts = mutableListOf<Part>()
        for (sx in floatArrayOf(0.8f, -0.8f)) for (sz in floatArrayOf(0.8f, -0.8f)) {
            parts.add(Part(box(0.16f, 3.0f, 0.16f), floatArrayOf(sx, 1.5f, sz)))
        }
        for (sx in floatArrayOf(0.8f, -0.8f)) for (sign in floatArrayOf(0.66f, -0.66f)) {
            parts.add(Part(box(0.05f, 2.6f, 0.05f), floatArrayOf(sx, 1.5f, 0f), floatArrayOf(sign, 0f, 0f)))
        }
        for (sz in floatArrayOf(0.8f, -0.8f)) for (sign in floatArrayOf(0.66f, -0.66f)) {
            parts.add(Part(box(0.05f, 2.6f, 0.05f), floatArrayOf(0f, 1.5f, sz), floatArrayOf(0f, 0f, sign)))
        }
        for (y in floatArrayOf(1.0f, 2.0f)) {
            parts.add(Part(box(1.7f, 0.06f, 0.06f), floatArrayOf(0f, y, 0.8f)))
            parts.add(Part(box(1.7f, 0.06f, 0.06f), floatArrayOf(0f, y, -0.8f)))
            parts.add(Part(box(0.06f, 0.06f, 1.7f), floatArrayOf(0.8f, y, 0f)))
            parts.add(Part(box(0.06f, 0.06f, 1.7f), floatArrayOf(-0.8f, y, 0f)))
        }
        for (sx in floatArrayOf(1.05f, -1.05f)) for (sz in floatArrayOf(1.05f, -1.05f)) {
            parts.add(Part(box(0.05f, 0.5f, 0.05f), floatArrayOf(sx, 3.3f, sz)))
        }
        parts.add(Part(box(2.2f, 0.05f, 0.05f), floatArrayOf(0f, 3.55f, 1.05f)))
        parts.add(Part(box(2.2f, 0.05f, 0.05f), floatArrayOf(0f, 3.55f, -1.05f)))
        parts.add(Part(box(0.05f, 0.05f, 2.2f), floatArrayOf(1.05f, 3.55f, 0f)))
        parts.add(Part(box(0.05f, 0.05f, 2.2f), floatArrayOf(-1.05f, 3.55f, 0f)))
        parts.add(Part(box(0.05f, 3.0f, 0.05f), floatArrayOf(0.25f, 1.5f, -0.9f)))
        parts.add(Part(box(0.05f, 3.0f, 0.05f), floatArrayOf(-0.25f, 1.5f, -0.9f)))
        for (i in 0 until 6) {
            parts.add(Part(box(0.5f, 0.04f, 0.04f), floatArrayOf(0f, 0.4f + i * 0.5f, -0.9f)))
        }
        return merge("Вышка · ферма с раскосами", parts)
    }

    fun towerPlatform(): MeshData =
        merge("Вышка · настил", listOf(Part(box(2.3f, 0.14f, 2.3f, 0.03f), floatArrayOf(0f, 3.0f, 0f))))

    fun ropePlaceholder(): MeshData = box(0.05f, 0.05f, 0.05f, 0.01f)

    fun lantern(): MeshData = merge("Фонарь вышки", listOf(
        Part(box(0.06f, 0.5f, 0.06f, 0.01f), floatArrayOf(0f, 0.25f, 0f)),
        Part(ProceduralMeshFactory.ellipsoid("globe", 0.09f, 0.11f, 0.09f, 10, 8), floatArrayOf(0f, 0.56f, 0f)),
        Part(box(0.16f, 0.03f, 0.16f, 0.01f), floatArrayOf(0f, 0.68f, 0f))
    ))

    fun brazier(): MeshData = merge("Жаровня плота", listOf(
        Part(ProceduralMeshFactory.lathe("bowl", listOf(0.0f to 0.0f, 0.12f to 0.02f, 0.16f to 0.10f, 0.14f to 0.12f), 12), floatArrayOf(0f, 0f, 0f)),
        Part(ProceduralMeshFactory.ellipsoid("coal", 0.10f, 0.05f, 0.10f, 10, 6), floatArrayOf(0f, 0.10f, 0f))
    ))

    fun hookClaw(): MeshData = merge("Крюк · клешня", listOf(
        Part(ProceduralMeshFactory.lathe("shank", listOf(0.0f to 0.0f, 0.045f to 0.02f, 0.03f to 0.10f, 0.0f to 0.13f), 10), floatArrayOf(0f, 0f, 0f)),
        Part(ProceduralMeshFactory.torus("ring", 0.05f, 0.012f, 10, 6), floatArrayOf(0f, 0.11f, 0f)),
        Part(box(0.015f, 0.08f, 0.015f, 0.005f), floatArrayOf(0.05f, 0.14f, 0f), floatArrayOf(0f, 0f, -0.5f)),
        Part(box(0.015f, 0.08f, 0.015f, 0.005f), floatArrayOf(-0.025f, 0.14f, 0.043f), floatArrayOf(0.5f, 0f, 0.25f)),
        Part(box(0.015f, 0.08f, 0.015f, 0.005f), floatArrayOf(-0.025f, 0.14f, -0.043f), floatArrayOf(-0.5f, 0f, 0.25f))
    ))
}
