package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.sqrt

/**
 * Bounded, dependency-free reader for binary glTF 2.0 (GLB).
 * Supports embedded BIN buffers, triangle primitives, POSITION/NORMAL/TEXCOORD_0,
 * unsigned byte/short/int indices, node transforms and PBR baseColorFactor.
 */
object GlbImporter {
    data class Part(
        /** Normalized, node-transformed mesh used by the current viewport renderer. */
        val mesh: MeshData,
        val material: PbrMaterial,
        /** Original glTF instance identity; -1 means the file had no node scene graph. */
        val nodeIndex: Int = -1,
        val meshIndex: Int = -1,
        val primitiveIndex: Int = -1,
        /** Original primitive vertices when preserved; otherwise aliases the normalized static mesh to save memory. */
        val sourceMesh: MeshData = mesh,
        /** Column-major source-node local-to-world matrix from the glTF scene graph. */
        val sourceNodeWorldMatrix: List<Float> = listOf(
            1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 0f,0f,0f,1f
        ),
        /** Column-major world-to-Ella normalization matrix (centering, axis conversion and scale). */
        val modelNormalizationMatrix: List<Float> = listOf(
            1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 0f,0f,0f,1f
        )
    )

    data class AccessorInfo(val index: Int, val count: Int, val type: String, val componentType: Int, val uses: List<String>)
    data class Analysis(
        val meshCount: Int, val primitiveCount: Int, val triangleCount: Long,
        val accessors: List<AccessorInfo>, val estimatedNumericBytes: Long
    ) {
        fun diagnosticText(): String {
            val largest = accessors.maxByOrNull { it.count }
            val largestText = if (largest == null) {
                "accessors отсутствуют"
            } else {
                val usage = largest.uses.joinToString().ifBlank { "не используется примитивом" }
                "максимальный accessor #" + largest.index + ": count=" + largest.count +
                    ", type=" + largest.type + ", componentType=" + largest.componentType + ", назначение=" + usage
            }
            val overLimit = accessors.filter { item ->
                val isIndexData = item.uses.any { it.endsWith("INDICES") }
                item.count > if (isIndexData) 2_000_000 else 1_000_000
            }
            val overText = if (overLimit.isEmpty()) "accessor count в пределах безопасных лимитов" else
                overLimit.joinToString("; ") { item ->
                    val usage = item.uses.joinToString().ifBlank { "неизвестное назначение" }
                    "#" + item.index + " count=" + item.count + " (" + usage + ")"
                }
            return "GLB JSON: meshes=$meshCount, primitives=$primitiveCount, triangles=$triangleCount; " +
                "$largestText; $overText; оценка 32-битного представления числовых данных=${estimatedNumericBytes / (1024 * 1024)} МБ (без boxed-объектов Kotlin и временных копий)."
        }
    }

    /** Reads only the GLB header and JSON chunk; vertex/index payloads are never decoded. */
    fun analyze(bytes: ByteArray): Analysis {
        require(bytes.size in 20..(64 * 1024 * 1024)) { "GLB size must be between 20 bytes and 64 MB" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(buffer.int == 0x46546C67) { "Файл не является GLB (glTF 2.0)" }
        require(buffer.int == 2) { "Поддерживается только glTF 2.0" }
        val declaredLength = buffer.int
        require(declaredLength in 20..bytes.size) { "Повреждён заголовок GLB" }
        var root: JSONObject? = null
        while (buffer.position() + 8 <= declaredLength) {
            val length = buffer.int
            val type = buffer.int
            require(length >= 0 && buffer.position().toLong() + length <= declaredLength) { "Повреждён chunk GLB" }
            if (type == 0x4E4F534A) {
                val chunk = ByteArray(length)
                buffer.get(chunk)
                root = JSONObject(String(chunk, Charsets.UTF_8).trimEnd('\u0000', ' ', '\n', '\r', '\t'))
            } else buffer.position(buffer.position() + length)
        }
        val json = root ?: error("В GLB отсутствует JSON chunk")
        val accessorsJson = json.optJSONArray("accessors") ?: JSONArray()
        val uses = Array(accessorsJson.length()) { linkedSetOf<String>() }
        val meshes = json.optJSONArray("meshes") ?: JSONArray()
        var primitiveCount = 0
        var triangleCount = 0L
        for (meshIndex in 0 until meshes.length()) {
            val primitives = meshes.optJSONObject(meshIndex)?.optJSONArray("primitives") ?: continue
            for (primitiveIndex in 0 until primitives.length()) {
                val primitive = primitives.optJSONObject(primitiveIndex) ?: continue
                primitiveCount++
                val attributes = primitive.optJSONObject("attributes")
                if (attributes != null) {
                    for (semantic in listOf("POSITION", "NORMAL", "TEXCOORD_0", "TANGENT", "COLOR_0", "JOINTS_0", "WEIGHTS_0")) {
                        val index = attributes.optInt(semantic, -1)
                        if (index in uses.indices) uses[index].add("mesh $meshIndex primitive $primitiveIndex $semantic")
                    }
                }
                val positionIndex = attributes?.optInt("POSITION", -1) ?: -1
                val count = if (primitive.has("indices")) {
                    val index = primitive.optInt("indices", -1)
                    if (index in 0 until accessorsJson.length()) accessorsJson.optJSONObject(index)?.optInt("count", 0) ?: 0 else 0
                } else if (positionIndex in 0 until accessorsJson.length()) {
                    accessorsJson.optJSONObject(positionIndex)?.optInt("count", 0) ?: 0
                } else 0
                if (count > 0) triangleCount += count.toLong() / 3L
                val indexAccessor = primitive.optInt("indices", -1)
                if (indexAccessor in uses.indices) uses[indexAccessor].add("mesh $meshIndex primitive $primitiveIndex INDICES")
            }
        }
        val accessors = (0 until accessorsJson.length()).map { index ->
            val accessor = accessorsJson.optJSONObject(index) ?: JSONObject()
            AccessorInfo(index, accessor.optInt("count", -1), accessor.optString("type", "UNKNOWN"),
                accessor.optInt("componentType", -1), uses[index].toList())
        }
        val numericBytes = accessors.sumOf { info ->
            val components = when (info.type) {
                "SCALAR" -> 1L; "VEC2" -> 2L; "VEC3" -> 3L; "VEC4" -> 4L
                "MAT2" -> 4L; "MAT3" -> 9L; "MAT4" -> 16L; else -> 0L
            }
            if (info.count > 0) info.count.toLong() * components * 4L else 0L
        }
        return Analysis(meshes.length(), primitiveCount, triangleCount, accessors, numericBytes)
    }

    private data class PrimitiveData(val mesh: MeshData, val materialIndex: Int)
    private data class NodeData(val mesh: Int, val matrix: FloatArray, val children: List<Int>, val name: String)

    fun read(bytes: ByteArray, preserveSourceMesh: Boolean = true): List<Part> {
        require(bytes.size in 20..(64 * 1024 * 1024)) { "GLB size must be between 20 bytes and 64 MB" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(buffer.int == 0x46546C67) { "Файл не является GLB (glTF 2.0)" }
        require(buffer.int == 2) { "Поддерживается только glTF 2.0" }
        val declaredLength = buffer.int
        require(declaredLength in 20..bytes.size) { "Повреждён заголовок GLB" }
        var json: JSONObject? = null
        var binary: ByteBuffer? = null
        while (buffer.position() + 8 <= declaredLength) {
            val length = buffer.int
            val type = buffer.int
            require(length >= 0 && buffer.position().toLong() + length <= declaredLength) { "Повреждён chunk GLB" }
            when (type) {
                0x4E4F534A -> {
                    val chunk = ByteArray(length)
                    buffer.get(chunk)
                    json = JSONObject(String(chunk, Charsets.UTF_8).trimEnd('\u0000', ' ', '\n', '\r', '\t'))
                }
                0x004E4942 -> {
                    val chunk = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
                    chunk.limit(length)
                    binary = chunk
                    buffer.position(buffer.position() + length)
                }
                else -> buffer.position(buffer.position() + length)
            }
        }
        val root = json ?: error("В GLB отсутствует JSON chunk")
        val bin = binary ?: error("В GLB отсутствует встроенный BIN buffer")
        val buffers = root.optJSONArray("buffers") ?: error("В GLB отсутствует buffers")
        require(buffers.length() == 1) { "Поддерживается один встроенный GLB buffer" }
        val declaredBufferLength = buffers.getJSONObject(0).optInt("byteLength", -1)
        require(declaredBufferLength in 0..bin.limit()) { "Некорректная длина BIN buffer" }
        val views = root.optJSONArray("bufferViews") ?: JSONArray()
        val accessors = root.optJSONArray("accessors") ?: JSONArray()
        fun accessor(index: Int): JSONObject {
            require(index in 0 until accessors.length()) { "Accessor index out of range" }
            return accessors.getJSONObject(index)
        }
        fun componentSize(type: Int) = when(type) { 5120,5121 -> 1; 5122,5123 -> 2; 5125,5126 -> 4; else -> error("Unsupported accessor componentType $type") }
        fun componentValue(at: Int, type: Int, normalized: Boolean): Float {
            val v: Float = when(type) {
                5120 -> bin.get(at).toFloat()
                5121 -> (bin.get(at).toInt() and 255).toFloat()
                5122 -> bin.getShort(at).toInt().toFloat()
                5123 -> (bin.getShort(at).toInt() and 65535).toFloat()
                5125 -> (bin.getInt(at).toLong() and 0xffffffffL).toFloat()
                5126 -> bin.getFloat(at)
                else -> error("Unsupported component type")
            }
            if (!normalized) return v
            return when(type) {
                5120 -> (v / 127f).coerceAtLeast(-1f)
                5121 -> v / 255f
                5122 -> (v / 32767f).coerceAtLeast(-1f)
                5123 -> v / 65535f
                else -> v
            }
        }
        fun readAccessor(index: Int, expected: String): Pair<List<Float>, JSONObject> {
            val a = accessor(index)
            require(a.optString("type") == expected) { "Accessor $index must be $expected" }
            require(!a.has("sparse")) { "Sparse GLB accessors are not supported" }
            val viewIndex = a.optInt("bufferView", -1)
            require(viewIndex in 0 until views.length()) { "Sparse or missing bufferView is not supported" }
            val view = views.getJSONObject(viewIndex)
            require(view.optInt("buffer", 0) == 0) { "Only embedded buffer 0 is supported" }
            val comp = a.optInt("componentType")
            val size = componentSize(comp)
            val count = a.optInt("count", -1)
            val components = when(expected) { "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; else -> error("Unsupported accessor type") }
            require(count in 1..1_000_000) {
                "Accessor #$index ($expected) count=$count exceeds import limit 1,000,000; inspect GLB ANALYSIS for its primitive/semantic."
            }
            val elementBytes = size * components
            val stride = view.optInt("byteStride", elementBytes)
            require(stride >= elementBytes && stride <= 252) { "Invalid accessor stride" }
            val viewOffset = view.optInt("byteOffset", 0)
            val viewLength = view.optInt("byteLength", -1)
            val accessorOffset = a.optInt("byteOffset", 0)
            val accessorEnd = accessorOffset.toLong() + (count - 1L) * stride + elementBytes
            require(viewOffset >= 0 && viewLength >= 0 &&
                viewOffset.toLong() + viewLength <= declaredBufferLength &&
                accessorOffset >= 0 && accessorEnd <= viewLength) { "Accessor exceeds its GLB bufferView" }
            val start = viewOffset + accessorOffset
            require(start.toLong() + (count - 1L) * stride + elementBytes <= declaredBufferLength) { "Accessor exceeds BIN buffer" }
            val normalized = a.optBoolean("normalized", false)
            val values = ArrayList<Float>(count * components)
            for (i in 0 until count) for (j in 0 until components) {
                val value = componentValue(start + i * stride + j * size, comp, normalized)
                require(value.isFinite()) { "Accessor contains non-finite values" }
                values.add(value)
            }
            return values to a
        }
        fun readIndices(index: Int, vertexCount: Int): List<Int> {
            val a = accessor(index)
            require(a.optString("type") == "SCALAR") { "Index accessor must be SCALAR" }
            require(!a.has("sparse")) { "Sparse GLB index accessors are not supported" }
            val viewIndex = a.optInt("bufferView", -1)
            require(viewIndex in 0 until views.length()) { "Index accessor has no valid bufferView" }
            val view = views.getJSONObject(viewIndex)
            require(view.optInt("buffer", 0) == 0) { "Only embedded buffer 0 is supported" }
            val componentType = a.optInt("componentType", -1)
            require(componentType in listOf(5121, 5123, 5125)) { "Indices must be unsigned integers" }
            val size = componentSize(componentType)
            val count = a.optInt("count", -1)
            require(count in 3..2_000_000 && count % 3 == 0) {
                "Index accessor #$index count=$count is outside the safe import range (3..2,000,000) or is not triangles."
            }
            val stride = view.optInt("byteStride", size)
            require(stride >= size && stride <= 252) { "Invalid index accessor stride" }
            val viewOffset = view.optInt("byteOffset", 0)
            val viewLength = view.optInt("byteLength", -1)
            val accessorOffset = a.optInt("byteOffset", 0)
            val end = accessorOffset.toLong() + (count - 1L) * stride + size
            require(viewOffset >= 0 && viewLength >= 0 &&
                viewOffset.toLong() + viewLength <= declaredBufferLength &&
                accessorOffset >= 0 && end <= viewLength) { "Index accessor exceeds its GLB bufferView" }
            val start = viewOffset.toLong() + accessorOffset
            require(start + (count - 1L) * stride + size <= declaredBufferLength) { "Index accessor exceeds BIN buffer" }
            val result = ArrayList<Int>(count)
            for (i in 0 until count) {
                val at = (start + i.toLong() * stride).toInt()
                val value = when (componentType) {
                    5121 -> bin.get(at).toInt() and 0xff
                    5123 -> bin.getShort(at).toInt() and 0xffff
                    5125 -> {
                        val unsigned = bin.getInt(at).toLong() and 0xffffffffL
                        require(unsigned <= Int.MAX_VALUE) { "Index value exceeds supported signed integer range" }
                        unsigned.toInt()
                    }
                    else -> error("Unsupported index component type")
                }
                require(value in 0 until vertexCount) { "Index $i references vertex $value outside 0 until $vertexCount" }
                result.add(value)
            }
            return result
        }
        val materialJson = root.optJSONArray("materials") ?: JSONArray()
        val materials = (0 until materialJson.length()).map { i ->
            val m = materialJson.getJSONObject(i)
            val pbr = m.optJSONObject("pbrMetallicRoughness") ?: JSONObject()
            val color = pbr.optJSONArray("baseColorFactor") ?: JSONArray(listOf(0.8,0.8,0.8,1.0))
            PbrMaterial(name=m.optString("name", "Material ${i+1}").take(80),
                baseColorR=color.optDouble(0,0.8).toFloat().coerceIn(0f,1f),
                baseColorG=color.optDouble(1,0.8).toFloat().coerceIn(0f,1f),
                baseColorB=color.optDouble(2,0.8).toFloat().coerceIn(0f,1f),
                baseColorA=color.optDouble(3,1.0).toFloat().coerceIn(0f,1f),
                metallic=pbr.optDouble("metallicFactor",0.0).toFloat().coerceIn(0f,1f),
                roughness=pbr.optDouble("roughnessFactor",0.7).toFloat().coerceIn(0.04f,1f))
        }.ifEmpty { listOf(PbrMaterial(name="Default")) }
        val meshJson = root.optJSONArray("meshes") ?: error("В GLB нет meshes")
        require(meshJson.length() in 1..256) { "Количество мешей GLB превышает лимит 256" }
        val meshes = (0 until meshJson.length()).map { mi ->
            val m = meshJson.getJSONObject(mi)
            val primitives = m.optJSONArray("primitives") ?: error("Mesh $mi has no primitives")
            (0 until primitives.length()).map { pi ->
                val p = primitives.getJSONObject(pi)
                require(p.optInt("mode",4) == 4) { "Поддерживаются только треугольные примитивы" }
                val attrs = p.optJSONObject("attributes") ?: error("Primitive has no attributes")
                val posIndex = attrs.optInt("POSITION",-1)
                require(posIndex >= 0) { "Primitive has no POSITION" }
                val (positions, _) = readAccessor(posIndex,"VEC3")
                val vertexCount = positions.size/3
                val normalsIndex = attrs.optInt("NORMAL",-1)
                val normals = if(normalsIndex>=0) readAccessor(normalsIndex,"VEC3").first else emptyList()
                val uvIndex = attrs.optInt("TEXCOORD_0",-1)
                val uvs = if(uvIndex>=0) readAccessor(uvIndex,"VEC2").first else emptyList()
                require(normals.isEmpty() || normals.size==positions.size) { "NORMAL count mismatch" }
                require(uvs.isEmpty() || uvs.size==vertexCount*2) { "TEXCOORD_0 count mismatch" }
                val indices = if(p.has("indices")) readIndices(p.getInt("indices"),vertexCount) else (0 until vertexCount).toList()
                require(indices.isNotEmpty() && indices.size%3==0 && indices.size<=2_000_000) { "Primitive exceeds triangle/index limits (2,000,000 indices)" }
                val matIndex=p.optInt("material",0).coerceIn(0,materials.lastIndex)
                val mesh=MeshData(name=(m.optString("name","Mesh ${mi+1}")+" · часть ${pi+1}").take(80),
                    positions=positions,indices=indices,normals=normals,uvs=uvs)
                require(mesh.validate().isEmpty()) { mesh.validate().joinToString("; ") }
                PrimitiveData(mesh,matIndex)
            }
        }
        val nodesJson=root.optJSONArray("nodes") ?: JSONArray()
        val nodes=(0 until nodesJson.length()).map { i ->
            val n=nodesJson.getJSONObject(i)
            val matrix=if(n.has("matrix")) {
                val a=n.getJSONArray("matrix");require(a.length()==16)
                FloatArray(16){a.getDouble(it).toFloat()}
            } else {
                val t=n.optJSONArray("translation") ?: JSONArray(listOf(0.0,0.0,0.0))
                val s=n.optJSONArray("scale") ?: JSONArray(listOf(1.0,1.0,1.0))
                val q=n.optJSONArray("rotation") ?: JSONArray(listOf(0.0,0.0,0.0,1.0))
                val x=q.optDouble(0,0.0).toFloat();val y=q.optDouble(1,0.0).toFloat()
                val z=q.optDouble(2,0.0).toFloat();val w=q.optDouble(3,1.0).toFloat()
                val sx=s.optDouble(0,1.0).toFloat();val sy=s.optDouble(1,1.0).toFloat();val sz=s.optDouble(2,1.0).toFloat()
                floatArrayOf(
                    (1-2*(y*y+z*z))*sx, 2*(x*y+z*w)*sx, 2*(x*z-y*w)*sx, 0f,
                    2*(x*y-z*w)*sy, (1-2*(x*x+z*z))*sy, 2*(y*z+x*w)*sy, 0f,
                    2*(x*z+y*w)*sz, 2*(y*z-x*w)*sz, (1-2*(x*x+y*y))*sz, 0f,
                    t.optDouble(0,0.0).toFloat(),t.optDouble(1,0.0).toFloat(),t.optDouble(2,0.0).toFloat(),1f)
            }
            val children=n.optJSONArray("children") ?: JSONArray()
            NodeData(n.optInt("mesh",-1),matrix,(0 until children.length()).map{children.getInt(it)},n.optString("name","Node ${i+1}").take(80))
        }
        fun multiply(a:FloatArray,b:FloatArray):FloatArray {
            val o=FloatArray(16)
            for(c in 0..3)for(r in 0..3)for(k in 0..3)o[c*4+r]+=a[k*4+r]*b[c*4+k]
            return o
        }
        val identity=floatArrayOf(1f,0f,0f,0f,0f,1f,0f,0f,0f,0f,1f,0f,0f,0f,0f,1f)
        data class Instance(
            val primitive: PrimitiveData,
            val nodeName: String,
            val matrix: FloatArray,
            val nodeIndex: Int,
            val meshIndex: Int,
            val primitiveIndex: Int
        )
        val instances=mutableListOf<Instance>()
        fun visit(nodeIndex:Int,parent:FloatArray,depth:Int) {
            require(depth<=64 && nodeIndex in nodes.indices) { "Invalid/cyclic node hierarchy" }
            val node=nodes[nodeIndex];val world=multiply(parent,node.matrix)
            if(node.mesh>=0) {
                require(node.mesh in meshes.indices) { "Node references missing mesh" }
                meshes[node.mesh].forEachIndexed { primitiveIndex, primitive ->
                    instances.add(Instance(primitive,node.name,world,nodeIndex,node.mesh,primitiveIndex))
                }
            }
            node.children.forEach { visit(it,world,depth+1) }
        }
        if(nodes.isNotEmpty()) {
            val childSet=nodes.flatMap{it.children}.toSet()
            val sceneIndex=root.optInt("scene",0)
            val scenes=root.optJSONArray("scenes")
            val roots=if(scenes!=null && sceneIndex in 0 until scenes.length()) {
                val a=scenes.getJSONObject(sceneIndex).optJSONArray("nodes") ?: JSONArray()
                (0 until a.length()).map{a.getInt(it)}
            } else nodes.indices.filter{it !in childSet}
            roots.forEach{visit(it,identity,0)}
        }
        if(instances.isEmpty()) meshes.forEachIndexed { meshIndex, list ->
            list.forEachIndexed { primitiveIndex, primitive ->
                instances.add(Instance(primitive,"Mesh ${meshIndex+1}",identity,-1,meshIndex,primitiveIndex))
            }
        }
        require(instances.size in 1..256) { "GLB must contain 1–256 renderable parts" }
        val instanceCounts = instances.groupingBy { it.meshIndex to it.primitiveIndex }.eachCount()
        var minX=Float.POSITIVE_INFINITY;var minY=minX;var minZ=minX
        var maxX=Float.NEGATIVE_INFINITY;var maxY=maxX;var maxZ=maxX
        val transformed=instances.map { instance ->
            val primitive = instance.primitive
            val nodeName = instance.nodeName
            val matrix = instance.matrix
            val mesh = primitive.mesh
            val canTransformInPlace = !preserveSourceMesh &&
                instanceCounts[instance.meshIndex to instance.primitiveIndex] == 1
            @Suppress("UNCHECKED_CAST")
            val pos = if (canTransformInPlace) mesh.positions as MutableList<Float>
                else ArrayList<Float>(mesh.positions.size)
            var offset = 0
            while (offset + 2 < mesh.positions.size) {
                val x = mesh.positions[offset]
                val y = mesh.positions[offset + 1]
                val z = mesh.positions[offset + 2]
                val w = matrix[3] * x + matrix[7] * y + matrix[11] * z + matrix[15]
                val d = if (kotlin.math.abs(w) > 1e-8f) 1f / w else 1f
                val px = (matrix[0] * x + matrix[4] * y + matrix[8] * z + matrix[12]) * d
                val py = (matrix[1] * x + matrix[5] * y + matrix[9] * z + matrix[13]) * d
                val pz = (matrix[2] * x + matrix[6] * y + matrix[10] * z + matrix[14]) * d
                minX = minOf(minX, px); minY = minOf(minY, py); minZ = minOf(minZ, pz)
                maxX = maxOf(maxX, px); maxY = maxOf(maxY, py); maxZ = maxOf(maxZ, pz)
                if (canTransformInPlace) {
                    pos[offset] = px; pos[offset + 1] = py; pos[offset + 2] = pz
                } else {
                    pos.add(px); pos.add(py); pos.add(pz)
                }
                offset += 3
            }
            @Suppress("UNCHECKED_CAST")
            val normals: MutableList<Float> = if (mesh.normals.isEmpty()) mutableListOf() else if (canTransformInPlace) {
                mesh.normals as MutableList<Float>
            } else ArrayList<Float>(mesh.normals.size)
            var normalOffset = 0
            while (normalOffset + 2 < mesh.normals.size) {
                val x = matrix[0] * mesh.normals[normalOffset] +
                    matrix[4] * mesh.normals[normalOffset + 1] +
                    matrix[8] * mesh.normals[normalOffset + 2]
                val y = matrix[1] * mesh.normals[normalOffset] +
                    matrix[5] * mesh.normals[normalOffset + 1] +
                    matrix[9] * mesh.normals[normalOffset + 2]
                val z = matrix[2] * mesh.normals[normalOffset] +
                    matrix[6] * mesh.normals[normalOffset + 1] +
                    matrix[10] * mesh.normals[normalOffset + 2]
                val len = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-8f)
                val nx = x / len; val ny = y / len; val nz = z / len
                if (canTransformInPlace) {
                    normals[normalOffset] = nx; normals[normalOffset + 1] = ny; normals[normalOffset + 2] = nz
                } else {
                    (normals as MutableList<Float>).add(nx)
                    (normals as MutableList<Float>).add(ny)
                    (normals as MutableList<Float>).add(nz)
                }
                normalOffset += 3
            }
            Triple(mesh.copy(name = (nodeName + " · " + mesh.name).take(80), positions = pos, normals = normals),
                primitive.materialIndex, instance)
        }
        val extentX = maxX - minX
        val extentY = maxY - minY
        val extentZ = maxZ - minZ
        val largestExtent = maxOf(extentX, extentY, extentZ).coerceAtLeast(1e-5f)
        val scale = 2.8f / largestExtent
        // Ella's editor uses Y-up. Some exporters (including the current model authoring
        // pipeline) emit Z-up coordinates without a compensating root-node rotation.
        // Rotate only when Z is clearly the dominant vertical axis.
        val zUp = extentZ > extentY * 1.25f && extentZ >= extentX
        val centerX=(minX+maxX)*0.5f;val centerY=(minY+maxY)*0.5f;val centerZ=(minZ+maxZ)*0.5f
        // Keep this matrix explicit: future skinning must transform source-local vertices
        // through the same normalization that the static viewport import currently applies.
        val normalizationMatrix = if (zUp) floatArrayOf(
            scale,0f,0f,0f,
            0f,0f,-scale,0f,
            0f,scale,0f,0f,
            -centerX*scale,-minZ*scale,centerY*scale,1f
        ) else floatArrayOf(
            scale,0f,0f,0f,
            0f,scale,0f,0f,
            0f,0f,scale,0f,
            -centerX*scale,-minY*scale,-centerZ*scale,1f
        )
        return transformed.map { (mesh, materialIndex, instance) ->
            // These are private ArrayLists created above. Normalize them in place so a large
            // Hunyuan mesh does not temporarily coexist with a second full set of boxed lists.
            @Suppress("UNCHECKED_CAST")
            val normalizedPositions = mesh.positions as MutableList<Float>
            var positionOffset = 0
            while (positionOffset + 2 < normalizedPositions.size) {
                val x = normalizedPositions[positionOffset]
                val y = normalizedPositions[positionOffset + 1]
                val z = normalizedPositions[positionOffset + 2]
                normalizedPositions[positionOffset] = (x - centerX) * scale
                normalizedPositions[positionOffset + 1] = if (zUp) (z - minZ) * scale else (y - minY) * scale
                normalizedPositions[positionOffset + 2] = if (zUp) -(y - centerY) * scale else (z - centerZ) * scale
                positionOffset += 3
            }
            if (zUp && mesh.normals.isNotEmpty()) {
                @Suppress("UNCHECKED_CAST")
                val normalizedNormals = mesh.normals as MutableList<Float>
                var normalOffset = 0
                while (normalOffset + 2 < normalizedNormals.size) {
                    val y = normalizedNormals[normalOffset + 1]
                    val z = normalizedNormals[normalOffset + 2]
                    normalizedNormals[normalOffset + 1] = z
                    normalizedNormals[normalOffset + 2] = -y
                    normalOffset += 3
                }
            }
            val normalized = mesh
            val withNormals = if (normalized.normals.isEmpty())
                ProceduralMeshFactory.withComputedNormals(normalized, smooth = true)
            else normalized
            val withUvs = if (withNormals.uvs.isEmpty())
                ProceduralMeshFactory.withCylindricalUv(withNormals)
            else withNormals
            require(withUvs.validate().isEmpty()) { withUvs.validate().joinToString("; ") }
            Part(
                mesh = withUvs,
                material = materials[materialIndex],
                nodeIndex = instance.nodeIndex,
                meshIndex = instance.meshIndex,
                primitiveIndex = instance.primitiveIndex,
                sourceMesh = if (preserveSourceMesh) instance.primitive.mesh else withUvs,
                sourceNodeWorldMatrix = instance.matrix.toList(),
                modelNormalizationMatrix = normalizationMatrix.toList()
            )
        }
    }
}
