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

    fun validate(materialCount: Int = 1): List<String> = buildList {
        if (id.isBlank()) add("Mesh id must not be blank")
        if (name.isBlank()) add("Mesh name must not be blank")
        if (positions.isEmpty() || positions.size % 3 != 0) add("Positions must contain xyz triples")
        if (positions.any { !it.isFinite() }) add("Positions contain a non-finite value")
        if (this@MeshData.indices.isEmpty() || this@MeshData.indices.size % 3 != 0) add("Indices must contain complete triangles")
        val indicesValid = this@MeshData.indices.all { it >= 0 && it < vertexCount }
        if (!indicesValid) add("An index is outside the vertex range")
        if (indicesValid && positions.size % 3 == 0 && this@MeshData.indices.size % 3 == 0) {
            this@MeshData.indices.chunked(3).forEachIndexed { triangleIndex, triangle ->
                val ia = triangle[0] * 3
                val ib = triangle[1] * 3
                val ic = triangle[2] * 3
                val duplicateVertex = triangle[0] == triangle[1] || triangle[1] == triangle[2] || triangle[2] == triangle[0]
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
                    add("Triangle $triangleIndex is degenerate (duplicate or zero-area vertices)")
                }
            }
        }
        if (normals.isNotEmpty() && normals.size != positions.size) add("Normals must be empty or contain one xyz normal per vertex")
        if (normals.any { !it.isFinite() }) add("Normals contain a non-finite value")
        if (normals.size == positions.size && normals.chunked(3).any { n -> n[0] * n[0] + n[1] * n[1] + n[2] * n[2] <= 1e-12f }) add("Normals must not contain a zero-length vector")
        if (uvs.isNotEmpty() && uvs.size != vertexCount * 2) add("UVs must be empty or contain one uv pair per vertex")
        if (uvs.any { !it.isFinite() }) add("UVs contain a non-finite value")
        if (materialCount < 1) add("At least one material slot is required")
        if (triangleMaterialSlots.isNotEmpty() && triangleMaterialSlots.size != triangleCount) {
            add("Triangle material slots must contain one entry per triangle")
        }
        if (triangleMaterialSlots.any { it !in 0 until materialCount }) add("A triangle references an unknown material slot")
        submeshes.forEachIndexed { index, submesh ->
            if (submesh.firstIndex < 0 || submesh.indexCount <= 0 ||
                submesh.firstIndex + submesh.indexCount > this@MeshData.indices.size || submesh.indexCount % 3 != 0) {
                add("Submesh $index has an invalid index range")
            }
            if (submesh.materialSlot !in 0 until materialCount) add("Submesh $index references an unknown material slot")
        }
    }
}

/**
 * Safe non-destructive mesh editing operations exposed to Ella's scene-action layer.
 * Each operation returns a new mesh; callers validate and upload it before committing.
 */
object MeshEditOperations {
    /**
     * Edits explicit mesh components by their stable vertex/triangle indices.
     * Moving shared vertices intentionally deforms all adjacent faces, as in vertex/edge/face edit mode.
     * Extrusion replaces the source triangle with a translated cap and three connecting side quads.
     */
    fun editComponent(
        mesh: MeshData,
        operation: String,
        indices: List<Int> = emptyList(),
        elementIndex: Int = -1,
        delta: List<Float> = emptyList()
    ): MeshData {
        val materialCount = maxOf(1, (mesh.triangleMaterialSlots + mesh.submeshes.map { it.materialSlot }).maxOrNull()?.plus(1) ?: 1)
        require(mesh.validate(materialCount).isEmpty()) { mesh.validate(materialCount).joinToString("; ") }
        require(delta.size == 3 && delta.all { it.isFinite() }) { "delta must contain three finite values" }
        val selected = when (operation.trim().lowercase()) {
            "move_vertex" -> {
                require(indices.isNotEmpty()) { "move_vertex requires one or more vertex indices" }
                indices.distinct().also { require(it.size == indices.size && it.all { index -> index in 0 until mesh.vertexCount }) { "Invalid or duplicate vertex index" } }
            }
            "move_edge" -> {
                require(indices.size == 2 && indices[0] != indices[1]) { "move_edge requires exactly two different vertex indices" }
                require(indices.all { it in 0 until mesh.vertexCount }) { "Edge vertex index is outside the mesh" }
                val edgeExists = mesh.indices.chunked(3).any { tri ->
                    val edges = listOf(tri[0] to tri[1], tri[1] to tri[2], tri[2] to tri[0])
                    edges.any { (a, b) -> (a == indices[0] && b == indices[1]) || (a == indices[1] && b == indices[0]) }
                }
                require(edgeExists) { "Selected vertices do not form a mesh edge" }
                indices
            }
            "move_face" -> {
                require(elementIndex in 0 until mesh.triangleCount) { "move_face requires a valid triangle element_index" }
                mesh.indices.subList(elementIndex * 3, elementIndex * 3 + 3)
            }
            "extrude_face" -> emptyList()
            else -> error("Unsupported component edit: $operation")
        }
        if (operation.trim().lowercase() != "extrude_face") {
            val positions = mesh.positions.toMutableList()
            selected.forEach { vertex ->
                val offset = vertex * 3
                positions[offset] += delta[0]
                positions[offset + 1] += delta[1]
                positions[offset + 2] += delta[2]
            }
            val moved = mesh.copy(positions = positions, normals = emptyList())
            val result = ProceduralMeshFactory.withComputedNormals(moved, true)
            require(result.validate(materialCount).isEmpty()) { result.validate(materialCount).joinToString("; ") }
            return result
        }

        require(elementIndex in 0 until mesh.triangleCount) { "extrude_face requires a valid triangle element_index" }
        val faceOffset = elementIndex * 3
        val a = mesh.indices[faceOffset]
        val b = mesh.indices[faceOffset + 1]
        val c = mesh.indices[faceOffset + 2]
        val originalMaterial = mesh.triangleMaterialSlots.getOrElse(elementIndex) { 0 }
        val positions = mesh.positions.toMutableList()
        val newVertices = listOf(a, b, c).map { old ->
            val base = old * 3
            val newIndex = positions.size / 3
            positions += mesh.positions[base] + delta[0]
            positions += mesh.positions[base + 1] + delta[1]
            positions += mesh.positions[base + 2] + delta[2]
            newIndex
        }
        val (aa, bb, cc) = newVertices
        val triangles = mesh.indices.chunked(3).mapIndexedNotNull { index, tri -> if (index == elementIndex) null else tri }
        val replacement = listOf(
            listOf(a, b, bb), listOf(a, bb, aa),
            listOf(b, c, cc), listOf(b, cc, bb),
            listOf(c, a, aa), listOf(c, aa, cc),
            listOf(aa, bb, cc)
        )
        val allTriangles = triangles.take(elementIndex) + replacement + triangles.drop(elementIndex)
        val newSlots = mesh.indices.chunked(3).mapIndexed { index, _ ->
            mesh.triangleMaterialSlots.getOrElse(index) { 0 }
        }.let { slots -> slots.take(elementIndex) + List(replacement.size) { originalMaterial } + slots.drop(elementIndex + 1) }
        val newUvs = if (mesh.uvs.isEmpty()) emptyList() else {
            val values = mesh.uvs.toMutableList()
            listOf(a, b, c).forEach { old ->
                values += mesh.uvs[old * 2]
                values += mesh.uvs[old * 2 + 1]
            }
            values
        }
        val indexCountDelta = replacement.size * 3 - 3
        val updatedSubmeshes = mesh.submeshes.map { submesh ->
            val firstTriangle = submesh.firstIndex / 3
            val endTriangle = (submesh.firstIndex + submesh.indexCount) / 3
            when {
                elementIndex in firstTriangle until endTriangle ->
                    submesh.copy(indexCount = submesh.indexCount + indexCountDelta)
                firstTriangle > elementIndex ->
                    submesh.copy(firstIndex = submesh.firstIndex + indexCountDelta)
                else -> submesh
            }
        }
        val edited = MeshData(
            id = mesh.id, name = mesh.name, positions = positions,
            indices = allTriangles.flatten(), uvs = newUvs,
            triangleMaterialSlots = if (mesh.triangleMaterialSlots.isEmpty()) emptyList() else newSlots,
            submeshes = updatedSubmeshes
        )
        val result = ProceduralMeshFactory.withComputedNormals(edited, true)
        val errors = result.validate(materialCount)
        require(errors.isEmpty()) { errors.joinToString("; ") }
        return result
    }

    fun apply(mesh: MeshData, operation: String, smoothNormals: Boolean = true): MeshData {
        val materialCount = maxOf(1, (mesh.triangleMaterialSlots + mesh.submeshes.map { it.materialSlot }).maxOrNull()?.plus(1) ?: 1)
        require(mesh.validate(materialCount).isEmpty()) { mesh.validate(materialCount).joinToString("; ") }
        val edited = when (operation.trim().lowercase()) {
            "subdivide" -> ProceduralMeshFactory.subdivide(mesh)
            "recalculate_normals" -> ProceduralMeshFactory.withComputedNormals(mesh, smoothNormals)
            "generate_cylindrical_uv" -> ProceduralMeshFactory.withCylindricalUv(mesh)
            "flip_faces" -> mesh.copy(
                indices = mesh.indices.chunked(3).flatMap { listOf(it[0], it[2], it[1]) },
                normals = mesh.normals.map { -it }
            )
            else -> error("Unsupported mesh operation: $operation")
        }
        val errors = edited.validate(materialCount)
        require(errors.isEmpty()) { errors.joinToString("; ") }
        return edited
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
