package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * Durable source-space data needed to deform a skinned primitive after a scene reload.
 * This is intentionally separate from the viewport mesh: meshData is already transformed
 * into Ella coordinates, while this payload retains the original mesh-local vertices.
 */
data class GlbSkinningSourceData(
    val mesh: MeshData,
    val nodeWorldMatrix: List<Float>,
    val modelNormalizationMatrix: List<Float>
) {
    fun toJsonString(): String {
        require(mesh.validate().isEmpty()) { "Invalid source mesh: ${mesh.validate().joinToString("; ")}" }
        require(nodeWorldMatrix.size == 16 && nodeWorldMatrix.all { it.isFinite() })
        require(modelNormalizationMatrix.size == 16 && modelNormalizationMatrix.all { it.isFinite() })
        return JSONObject()
            .put("version", 1)
            .put("mesh", JSONObject()
                .put("id", mesh.id)
                .put("name", mesh.name)
                .put("positions", JSONArray(mesh.positions))
                .put("indices", JSONArray(mesh.indices))
                .put("normals", JSONArray(mesh.normals))
                .put("uvs", JSONArray(mesh.uvs)))
            .put("nodeWorldMatrix", JSONArray(nodeWorldMatrix))
            .put("modelNormalizationMatrix", JSONArray(modelNormalizationMatrix))
            .toString()
    }

    companion object {
        fun fromJsonString(json: String): GlbSkinningSourceData {
            require(json.length in 2..(24 * 1024 * 1024)) { "Skinning source payload exceeds size limit" }
            val root = JSONObject(json)
            require(root.optInt("version", -1) == 1) { "Unsupported skinning source payload version" }
            val item = root.getJSONObject("mesh")
            fun floats(key: String, max: Int): List<Float> {
                val array = item.optJSONArray(key) ?: JSONArray()
                require(array.length() <= max) { "Skinning source $key exceeds limit" }
                return (0 until array.length()).map { array.getDouble(it).toFloat().also { value ->
                    require(value.isFinite()) { "Skinning source $key contains non-finite value" }
                } }
            }
            val positions = floats("positions", 786432)
            val indicesArray = item.optJSONArray("indices") ?: JSONArray()
            require(indicesArray.length() in 3..786432)
            val indices = (0 until indicesArray.length()).map {
                indicesArray.getLong(it).also { value -> require(value in 0..Int.MAX_VALUE.toLong()) }.toInt()
            }
            val mesh = MeshData(
                id = item.optString("id", "skinning-source"),
                name = item.optString("name", "Skinning source").take(80),
                positions = positions,
                indices = indices,
                normals = floats("normals", 786432),
                uvs = floats("uvs", 524288)
            )
            require(mesh.validate().isEmpty()) { "Invalid skinning source mesh: ${mesh.validate().joinToString("; ")}" }
            fun matrix(key: String): List<Float> {
                val array = root.optJSONArray(key) ?: error("Missing $key")
                require(array.length() == 16)
                return (0..15).map { array.getDouble(it).toFloat().also { value ->
                    require(value.isFinite()) { "$key contains non-finite value" }
                } }
            }
            return GlbSkinningSourceData(mesh, matrix("nodeWorldMatrix"), matrix("modelNormalizationMatrix"))
        }
    }
}
