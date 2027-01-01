package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * CPU-side mesh and scene data contract shared by editor tools and future native upload code.
 *
 * Coordinates are stored as flat, tightly-packed arrays:
 * positions/normals = xyz per vertex, UVs = uv per vertex.
 * Indices address vertices; submesh ranges address the index array.
 */
data class MeshSubmesh(
    val firstIndex: Int,
    val indexCount: Int,
    val materialSlot: Int = 0
)

data class PbrMaterial(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Material",
    val baseColorR: Float = 0.8f,
    val baseColorG: Float = 0.8f,
    val baseColorB: Float = 0.8f,
    val baseColorA: Float = 1f,
    val metallic: Float = 0f,
    val roughness: Float = 0.7f
) {
    fun validate(): List<String> = buildList {
        if (id.isBlank()) add("Material id must not be blank")
        if (name.isBlank()) add("Material name must not be blank")
        val color = listOf(baseColorR, baseColorG, baseColorB, baseColorA)
        if (color.any { !it.isFinite() || it !in 0f..1f }) add("Base color channels must be finite and in [0, 1]")
        if (!metallic.isFinite() || metallic !in 0f..1f) add("Metallic must be finite and in [0, 1]")
        if (!roughness.isFinite() || roughness !in 0.04f..1f) add("Roughness must be finite and in [0.04, 1]")
    }
}

data class MeshData(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Mesh",
    val positions: List<Float>,
    val indices: List<Int>,
    val normals: List<Float> = emptyList(),
    val uvs: List<Float> = emptyList(),
    /** One material-slot index per triangle. Empty means material 0 for the whole mesh. */
    val triangleMaterialSlots: List<Int> = emptyList(),
    val submeshes: List<MeshSubmesh> = emptyList()
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3

    fun validate(materialCount: Int = 1): List<String> {
        val errors = mutableListOf<String>()
        if (id.isBlank()) errors.add("Mesh id must not be blank")
        if (name.isBlank()) errors.add("Mesh name must not be blank")

        val positionsValid = positions.isNotEmpty() && positions.size % 3 == 0
        if (!positionsValid) errors.add("Positions must contain xyz triples")
        var nonFinitePositions = false
        for (value in positions) if (!value.isFinite()) { nonFinitePositions = true; break }
        if (nonFinitePositions) errors.add("Positions contain a non-finite value")

        val triangleIndices = indices
        if (triangleIndices.isEmpty() || triangleIndices.size % 3 != 0) {
            errors.add("Indices must contain complete triangles")
        }
        var indicesValid = positionsValid
        if (indicesValid) {
            for (index in triangleIndices) {
                if (index < 0 || index >= vertexCount) { indicesValid = false; break }
            }
        } else indicesValid = false
        if (!indicesValid && triangleIndices.isNotEmpty()) errors.add("An index is outside the vertex range")

        if (indicesValid && triangleIndices.size % 3 == 0) {
            var degenerateCount = 0
            var firstDegenerate = -1
            for (triangleIndex in 0 until triangleCount) {
                val base = triangleIndex * 3
                val i0 = triangleIndices[base]
                val i1 = triangleIndices[base + 1]
                val i2 = triangleIndices[base + 2]
                val ia = i0 * 3
                val ib = i1 * 3
                val ic = i2 * 3
                val duplicateVertex = i0 == i1 || i1 == i2 || i2 == i0
                val abx = positions[ib] - positions[ia]
                val aby = positions[ib + 1] - positions[ia + 1]
                val abz = positions[ib + 2] - positions[ia + 2]
                val acx = positions[ic] - positions[ia]
                val acy = positions[ic + 1] - positions[ia + 1]
                val acz = positions[ic + 2] - positions[ia + 2]
                val nx = aby * acz - abz * acy
                val ny = abz * acx - abx * acz
                val nz = abx * acy - aby * acx
                if (duplicateVertex || nx * nx + ny * ny + nz * nz <= 1e-16f) {
                    if (degenerateCount == 0) firstDegenerate = triangleIndex
                    degenerateCount++
                }
            }
            if (degenerateCount > 0) {
                errors.add("Mesh contains $degenerateCount degenerate triangles (first: $firstDegenerate)")
            }
        }

        if (normals.isNotEmpty() && normals.size != positions.size) {
            errors.add("Normals must be empty or contain one xyz normal per vertex")
        }
        var nonFiniteNormals = false
        for (value in normals) if (!value.isFinite()) { nonFiniteNormals = true; break }
        if (nonFiniteNormals) errors.add("Normals contain a non-finite value")
        if (normals.size == positions.size && normals.isNotEmpty()) {
            var zeroNormalCount = 0
            var offset = 0
            while (offset + 2 < normals.size) {
                val x = normals[offset]
                val y = normals[offset + 1]
                val z = normals[offset + 2]
                if (x * x + y * y + z * z <= 1e-12f) zeroNormalCount++
                offset += 3
            }
            if (zeroNormalCount > 0) errors.add("Normals contain $zeroNormalCount zero-length vectors")
        }

        if (uvs.isNotEmpty() && uvs.size != vertexCount * 2) {
            errors.add("UVs must be empty or contain one uv pair per vertex")
        }
        var nonFiniteUvs = false
        for (value in uvs) if (!value.isFinite()) { nonFiniteUvs = true; break }
        if (nonFiniteUvs) errors.add("UVs contain a non-finite value")

        if (materialCount < 1) errors.add("At least one material slot is required")
        if (triangleMaterialSlots.isNotEmpty() && triangleMaterialSlots.size != triangleCount) {
            errors.add("Triangle material slots must contain one entry per triangle")
        }
        for (slot in triangleMaterialSlots) {
            if (slot !in 0 until materialCount) {
                errors.add("A triangle references an unknown material slot")
                break
            }
        }
        submeshes.forEachIndexed { index, submesh ->
            if (submesh.firstIndex < 0 || submesh.indexCount <= 0 ||
                submesh.firstIndex + submesh.indexCount > triangleIndices.size || submesh.indexCount % 3 != 0) {
                errors.add("Submesh $index has an invalid index range")
            }
            if (submesh.materialSlot !in 0 until materialCount) {
                errors.add("Submesh $index references an unknown material slot")
            }
        }
        return errors
    }
}

/** A transformable, independently addressable scene component. */
data class SceneComponent(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val meshId: String? = null,
    val parentId: String? = null,
    val childIds: List<String> = emptyList(),
    val position: List<Float> = listOf(0f, 0f, 0f),
    val rotationEuler: List<Float> = listOf(0f, 0f, 0f),
    val scale: List<Float> = listOf(1f, 1f, 1f)
) {
    fun validate(): List<String> = buildList {
        if (id.isBlank()) add("Component id must not be blank")
        if (name.isBlank()) add("Component name must not be blank")
        if (position.size != 3 || position.any { !it.isFinite() }) add("Component position must be three finite values")
        if (rotationEuler.size != 3 || rotationEuler.any { !it.isFinite() }) add("Component rotation must be three finite values")
        if (scale.size != 3 || scale.any { !it.isFinite() || it <= 0f }) add("Component scale must be three positive finite values")
        if (childIds.any { it == id }) add("A component cannot be its own child")
    }
}

data class SceneGraph(
    val components: List<SceneComponent>,
    val meshes: List<MeshData>,
    val materials: List<PbrMaterial>
) {
    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        val componentById = components.associateBy { it.id }
        val meshById = meshes.associateBy { it.id }
        if (componentById.size != components.size) errors += "Component ids must be unique"
        if (meshById.size != meshes.size) errors += "Mesh ids must be unique"
        if (materials.map { it.id }.toSet().size != materials.size) errors += "Material ids must be unique"
        components.forEach { component ->
            errors += component.validate().map { "${component.name}: $it" }
            if (component.meshId != null && component.meshId !in meshById) errors += "${component.name}: referenced mesh does not exist"
            if (component.parentId != null && component.parentId !in componentById) errors += "${component.name}: parent does not exist"
            component.childIds.forEach { childId ->
                if (childId !in componentById) errors += "${component.name}: child $childId does not exist"
                else if (componentById[childId]?.parentId != component.id) errors += "${component.name}: parent/child links are inconsistent"
            }
        }
        meshes.forEach { mesh -> errors += mesh.validate(materials.size).map { "${mesh.name}: $it" } }
        materials.forEach { material -> errors += material.validate().map { "${material.name}: $it" } }

        // A parent chain must terminate; reject cycles before hierarchy traversal/render upload.
        components.forEach { start ->
            val visited = mutableSetOf<String>()
            var current: SceneComponent? = start
            while (current != null) {
                if (!visited.add(current.id)) {
                    errors += "Scene hierarchy contains a cycle at ${current.id}"
                    break
                }
                current = current.parentId?.let(componentById::get)
            }
        }
        return errors.distinct()
    }

    fun toJson(): JSONObject {
        val root = JSONObject().put("schemaVersion", 1)
        root.put("materials", JSONArray().apply {
            materials.forEach { m ->
                put(JSONObject().put("id", m.id).put("name", m.name)
                    .put("baseColor", JSONArray(listOf(m.baseColorR, m.baseColorG, m.baseColorB, m.baseColorA)))
                    .put("metallic", m.metallic).put("roughness", m.roughness))
            }
        })
        root.put("meshes", JSONArray().apply {
            meshes.forEach { mesh ->
                put(JSONObject().put("id", mesh.id).put("name", mesh.name)
                    .put("positions", JSONArray(mesh.positions)).put("indices", JSONArray(mesh.indices))
                    .put("normals", JSONArray(mesh.normals)).put("uvs", JSONArray(mesh.uvs))
                    .put("triangleMaterialSlots", JSONArray(mesh.triangleMaterialSlots))
                    .put("submeshes", JSONArray().apply {
                        mesh.submeshes.forEach { s -> put(JSONObject().put("firstIndex", s.firstIndex)
                            .put("indexCount", s.indexCount).put("materialSlot", s.materialSlot)) }
                    }))
            }
        })
        root.put("components", JSONArray().apply {
            components.forEach { c ->
                put(JSONObject().put("id", c.id).put("name", c.name)
                    .put("meshId", c.meshId).put("parentId", c.parentId)
                    .put("childIds", JSONArray(c.childIds))
                    .put("position", JSONArray(c.position)).put("rotationEuler", JSONArray(c.rotationEuler))
                    .put("scale", JSONArray(c.scale)))
            }
        })
        return root
    }

    companion object {
        fun fromJson(root: JSONObject): SceneGraph {
            require(root.optInt("schemaVersion", -1) == 1) { "Unsupported scene graph schema" }
            fun floats(array: JSONArray?) = (0 until (array?.length() ?: 0)).map { array!!.getDouble(it).toFloat() }
            fun ints(array: JSONArray?) = (0 until (array?.length() ?: 0)).map { array!!.getInt(it) }
            fun strings(array: JSONArray?) = (0 until (array?.length() ?: 0)).map { array!!.getString(it) }
            val materials = root.optJSONArray("materials") ?: JSONArray()
            val meshes = root.optJSONArray("meshes") ?: JSONArray()
            val components = root.optJSONArray("components") ?: JSONArray()
            val graph = SceneGraph(
                components = (0 until components.length()).map { i ->
                    val c = components.getJSONObject(i)
                    SceneComponent(c.getString("id"), c.getString("name"), c.optString("meshId").takeIf { it.isNotBlank() },
                        c.optString("parentId").takeIf { it.isNotBlank() }, strings(c.optJSONArray("childIds")),
                        floats(c.optJSONArray("position")), floats(c.optJSONArray("rotationEuler")), floats(c.optJSONArray("scale")))
                },
                meshes = (0 until meshes.length()).map { i ->
                    val m = meshes.getJSONObject(i)
                    val sub = m.optJSONArray("submeshes") ?: JSONArray()
                    MeshData(m.getString("id"), m.getString("name"), floats(m.optJSONArray("positions")),
                        ints(m.optJSONArray("indices")), floats(m.optJSONArray("normals")), floats(m.optJSONArray("uvs")),
                        ints(m.optJSONArray("triangleMaterialSlots")),
                        (0 until sub.length()).map { j -> sub.getJSONObject(j).let {
                            MeshSubmesh(it.getInt("firstIndex"), it.getInt("indexCount"), it.optInt("materialSlot", 0))
                        } })
                },
                materials = (0 until materials.length()).map { i ->
                    val m = materials.getJSONObject(i)
                    val color = m.optJSONArray("baseColor") ?: JSONArray(listOf(0.8, 0.8, 0.8, 1.0))
                    PbrMaterial(m.getString("id"), m.getString("name"), color.optDouble(0, 0.8).toFloat(),
                        color.optDouble(1, 0.8).toFloat(), color.optDouble(2, 0.8).toFloat(),
                        color.optDouble(3, 1.0).toFloat(), m.optDouble("metallic", 0.0).toFloat(),
                        m.optDouble("roughness", 0.7).toFloat())
                }
            )
            val errors = graph.validate()
            require(errors.isEmpty()) { errors.joinToString("; ") }
            return graph
        }
    }
}
