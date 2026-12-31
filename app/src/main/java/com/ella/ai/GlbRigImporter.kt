package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Reads the animation/skin authoring data from a bounded GLB 2.0 file.
 * This is a data import layer; it does not claim that the current Vulkan
 * renderer can deform vertices yet.
 */
object GlbRigImporter {
    data class Node(
        val index: Int,
        val name: String,
        val parentIndex: Int?,
        val translation: List<Float>,
        val rotation: List<Float>,
        val scale: List<Float>
    )

    data class Skin(
        val name: String,
        val skeletonRoot: Int?,
        val joints: List<Int>,
        /** Column-major inverse-bind matrices, one MAT4 per joint. */
        val inverseBindMatrices: List<List<Float>>
    )

    data class AnimationSampler(
        val inputTimes: List<Float>,
        val outputValues: List<Float>,
        val interpolation: String,
        val componentCount: Int
    )

    data class AnimationChannel(
        val samplerIndex: Int,
        val targetNode: Int,
        val path: String
    )

    data class Animation(
        val name: String,
        val samplers: List<AnimationSampler>,
        val channels: List<AnimationChannel>,
        val durationSeconds: Float
    )

    data class VertexInfluence(
        /** Joint indices are local to the node's glTF skin.joints array. */
        val joints: List<Int>,
        /** Normalized weights; the four values sum to one for influenced vertices. */
        val weights: List<Float>
    )

    data class MeshSkinBinding(
        val nodeIndex: Int,
        val meshIndex: Int,
        val skinIndex: Int,
        val primitiveIndex: Int,
        val influences: List<VertexInfluence>
    )

    data class Rig(
        val nodes: List<Node>,
        val skins: List<Skin>,
        val animations: List<Animation>,
        val meshSkinBindings: List<MeshSkinBinding> = emptyList()
    )

    fun toJsonString(rig: Rig): String {
        fun floats(values: List<Float>) = JSONArray().apply { values.forEach { put(it.toDouble()) } }
        return JSONObject()
            .put("schemaVersion", 1)
            .put("nodes", JSONArray().apply {
                rig.nodes.forEach { node ->
                    put(JSONObject().put("index", node.index).put("name", node.name)
                        .put("parentIndex", node.parentIndex ?: JSONObject.NULL)
                        .put("translation", floats(node.translation))
                        .put("rotation", floats(node.rotation))
                        .put("scale", floats(node.scale)))
                }
            })
            .put("skins", JSONArray().apply {
                rig.skins.forEach { skin ->
                    put(JSONObject().put("name", skin.name).put("skeletonRoot", skin.skeletonRoot ?: JSONObject.NULL)
                        .put("joints", JSONArray(skin.joints))
                        .put("inverseBindMatrices", JSONArray().apply {
                            skin.inverseBindMatrices.forEach { put(floats(it)) }
                        }))
                }
            })
            .put("animations", JSONArray().apply {
                rig.animations.forEach { animation ->
                    put(JSONObject().put("name", animation.name).put("durationSeconds", animation.durationSeconds.toDouble())
                        .put("samplers", JSONArray().apply {
                            animation.samplers.forEach { sampler ->
                                put(JSONObject().put("inputTimes", floats(sampler.inputTimes))
                                    .put("outputValues", floats(sampler.outputValues))
                                    .put("interpolation", sampler.interpolation)
                                    .put("componentCount", sampler.componentCount))
                            }
                        })
                        .put("channels", JSONArray().apply {
                            animation.channels.forEach { channel ->
                                put(JSONObject().put("samplerIndex", channel.samplerIndex)
                                    .put("targetNode", channel.targetNode).put("path", channel.path))
                            }
                        }))
                }
            })
            .put("meshSkinBindings", JSONArray().apply {
                rig.meshSkinBindings.forEach { binding ->
                    put(JSONObject()
                        .put("nodeIndex", binding.nodeIndex)
                        .put("meshIndex", binding.meshIndex)
                        .put("skinIndex", binding.skinIndex)
                        .put("primitiveIndex", binding.primitiveIndex)
                        .put("influences", JSONArray().apply {
                            binding.influences.forEach { influence ->
                                put(JSONObject().put("joints", JSONArray(influence.joints))
                                    .put("weights", floats(influence.weights)))
                            }
                        }))
                }
            }).toString()
    }

    /**
     * Restores the validated, self-contained rig snapshot stored in an Ella scene.
     * This makes imported animation data usable after the original GLB file is gone.
     */
    fun fromJsonString(json: String): Rig {
        require(json.length in 2..(32 * 1024 * 1024)) { "Rig payload exceeds size limit" }
        val root = JSONObject(json)
        require(root.optInt("schemaVersion", -1) == 1) { "Unsupported rig payload version" }

        fun floats(array: JSONArray, expected: Int? = null, max: Int = 1_048_576): List<Float> {
            require(array.length() <= max && (expected == null || array.length() == expected)) {
                "Rig float array has an invalid length"
            }
            return (0 until array.length()).map { index ->
                array.getDouble(index).toFloat().also { require(it.isFinite()) { "Rig contains a non-finite float" } }
            }
        }
        fun intArray(array: JSONArray, max: Int): List<Int> {
            require(array.length() <= max) { "Rig integer array exceeds limit" }
            return (0 until array.length()).map { index ->
                array.getLong(index).also { require(it in 0..Int.MAX_VALUE.toLong()) }.toInt()
            }
        }

        val nodesJson = root.optJSONArray("nodes") ?: JSONArray()
        require(nodesJson.length() in 0..4096) { "Rig must contain 1–4096 nodes" }
        val nodes = (0 until nodesJson.length()).map { index ->
            val item = nodesJson.getJSONObject(index)
            require(item.optInt("index", -1) == index) { "Rig node indices must be sequential" }
            val parent = if (item.isNull("parentIndex")) null else item.getInt("parentIndex")
            require(parent == null || parent in 0 until nodesJson.length() && parent != index) { "Rig node parent is invalid" }
            val translation = floats(item.getJSONArray("translation"), 3)
            val rotation = floats(item.getJSONArray("rotation"), 4)
            val scale = floats(item.getJSONArray("scale"), 3)
            val qLength = kotlin.math.sqrt(rotation.sumOf { (it * it).toDouble() }).toFloat()
            require(qLength > 1e-6f) { "Rig node has a zero quaternion" }
            Node(index, item.optString("name", "Node ${index + 1}").take(80), parent,
                translation, rotation, scale)
        }
        nodes.indices.forEach { start ->
            val visited = mutableSetOf<Int>()
            var current: Int? = start
            while (current != null) {
                require(visited.add(current)) { "Cycle in restored rig hierarchy" }
                current = nodes[current].parentIndex
            }
        }

        val skinsJson = root.optJSONArray("skins") ?: JSONArray()
        require(skinsJson.length() <= 64) { "Rig has too many skins" }
        val skins = (0 until skinsJson.length()).map { index ->
            val item = skinsJson.getJSONObject(index)
            val joints = intArray(item.getJSONArray("joints"), 256)
            require(joints.isNotEmpty() && joints.all { it in nodes.indices } && joints.toSet().size == joints.size) {
                "Rig skin contains invalid joints"
            }
            val skeleton = if (item.isNull("skeletonRoot")) null else item.getInt("skeletonRoot")
            require(skeleton == null || skeleton in nodes.indices) { "Rig skin skeleton root is invalid" }
            val matricesJson = item.getJSONArray("inverseBindMatrices")
            require(matricesJson.length() == joints.size) { "Inverse-bind matrix count mismatch" }
            val matrices = (0 until matricesJson.length()).map { floats(matricesJson.getJSONArray(it), 16) }
            Skin(item.optString("name", "Skin ${index + 1}").take(80), skeleton, joints, matrices)
        }

        val animationsJson = root.optJSONArray("animations") ?: JSONArray()
        require(animationsJson.length() <= 128) { "Rig has too many animations" }
        val animations = (0 until animationsJson.length()).map { animationIndex ->
            val item = animationsJson.getJSONObject(animationIndex)
            val samplersJson = item.optJSONArray("samplers") ?: JSONArray()
            val channelsJson = item.optJSONArray("channels") ?: JSONArray()
            require(samplersJson.length() in 1..512 && channelsJson.length() in 1..2048) {
                "Restored animation exceeds sampler/channel limits"
            }
            val samplers = (0 until samplersJson.length()).map { samplerIndex ->
                val sampler = samplersJson.getJSONObject(samplerIndex)
                val times = floats(sampler.getJSONArray("inputTimes"), max = 262144)
                val interpolation = sampler.optString("interpolation", "LINEAR")
                val components = sampler.optInt("componentCount", -1)
                val output = floats(sampler.getJSONArray("outputValues"), max = 1_048_576)
                require(times.isNotEmpty() && times.all { it >= 0f } &&
                    times.zipWithNext().all { it.first < it.second }) { "Restored animation times are invalid" }
                require(interpolation in setOf("LINEAR", "STEP", "CUBICSPLINE") && components in 3..4) {
                    "Restored animation sampler metadata is invalid"
                }
                val multiplier = if (interpolation == "CUBICSPLINE") 3 else 1
                require(output.size == times.size * components * multiplier) {
                    "Restored animation sampler output count mismatch"
                }
                AnimationSampler(times, output, interpolation, components)
            }
            val channels = (0 until channelsJson.length()).map { channelIndex ->
                val channel = channelsJson.getJSONObject(channelIndex)
                val samplerIndex = channel.optInt("samplerIndex", -1)
                val targetNode = channel.optInt("targetNode", -1)
                val path = channel.optString("path")
                require(samplerIndex in samplers.indices && targetNode in nodes.indices &&
                    path in setOf("translation", "rotation", "scale")) { "Restored animation channel is invalid" }
                require(samplers[samplerIndex].componentCount == if (path == "rotation") 4 else 3) {
                    "Restored animation channel dimension mismatch"
                }
                AnimationChannel(samplerIndex, targetNode, path)
            }
            val duration = samplers.maxOf { it.inputTimes.last() }
            val storedDuration = item.optDouble("durationSeconds", Double.NaN).toFloat()
            require(storedDuration.isFinite() && kotlin.math.abs(storedDuration - duration) <= 1e-4f) {
                "Restored animation duration does not match its samplers"
            }
            Animation(item.optString("name", "Animation ${animationIndex + 1}").take(80),
                samplers, channels, duration)
        }

        val bindingsJson = root.optJSONArray("meshSkinBindings") ?: JSONArray()
        require(bindingsJson.length() <= 256) { "Rig has too many mesh skin bindings" }
        val bindings = (0 until bindingsJson.length()).map { bindingIndex ->
            val item = bindingsJson.getJSONObject(bindingIndex)
            val nodeIndex = item.optInt("nodeIndex", -1)
            val meshIndex = item.optInt("meshIndex", -1)
            val skinIndex = item.optInt("skinIndex", -1)
            val primitiveIndex = item.optInt("primitiveIndex", -1)
            require(nodeIndex in nodes.indices && meshIndex >= 0 && skinIndex in skins.indices && primitiveIndex >= 0) {
                "Restored mesh skin binding identity is invalid"
            }
            val influencesJson = item.optJSONArray("influences") ?: error("Skin binding has no influences")
            require(influencesJson.length() in 1..262144) { "Skin binding vertex count exceeds limit" }
            val influences = (0 until influencesJson.length()).map { vertex ->
                val influence = influencesJson.getJSONObject(vertex)
                val joints = intArray(influence.getJSONArray("joints"), 4)
                val weights = floats(influence.getJSONArray("weights"), 4)
                require(joints.size == 4 && joints.all { it in skins[skinIndex].joints.indices } &&
                    weights.all { it >= 0f } && weights.sum().isFinite() && weights.sum() > 1e-8f) {
                    "Restored vertex skin influence is invalid"
                }
                val total = weights.sum()
                VertexInfluence(joints, weights.map { it / total })
            }
            MeshSkinBinding(nodeIndex, meshIndex, skinIndex, primitiveIndex, influences)
        }
        return Rig(nodes, skins, animations, bindings)
    }

    fun read(bytes: ByteArray): Rig {
        require(bytes.size in 20..(64 * 1024 * 1024)) { "GLB size must be between 20 bytes and 64 MB" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(buffer.int == 0x46546C67 && buffer.int == 2) { "Ожидается GLB версии 2.0" }
        val declaredLength = buffer.int
        require(declaredLength in 20..bytes.size) { "Повреждён заголовок GLB" }
        var json: JSONObject? = null
        var binary: ByteArray? = null
        while (buffer.position() + 8 <= declaredLength) {
            val length = buffer.int
            val type = buffer.int
            require(length >= 0 && buffer.position().toLong() + length <= declaredLength) { "Повреждён chunk GLB" }
            val chunk = ByteArray(length)
            buffer.get(chunk)
            when (type) {
                0x4E4F534A -> json = JSONObject(String(chunk, Charsets.UTF_8).trimEnd('\u0000', ' ', '\n', '\r', '\t'))
                0x004E4942 -> binary = chunk
            }
        }
        val root = json ?: error("В GLB отсутствует JSON chunk")
        val bin = binary ?: ByteArray(0)
        val buffers = root.optJSONArray("buffers") ?: JSONArray()
        val declaredBin = if (buffers.length() > 0) buffers.getJSONObject(0).optInt("byteLength", -1) else 0
        require(declaredBin in 0..bin.size) { "Некорректная длина BIN buffer" }
        val views = root.optJSONArray("bufferViews") ?: JSONArray()
        val accessors = root.optJSONArray("accessors") ?: JSONArray()

        fun readFloatAccessor(index: Int, expectedType: String): List<Float> {
            require(index in 0 until accessors.length()) { "Accessor index out of range" }
            val accessor = accessors.getJSONObject(index)
            require(accessor.optString("type") == expectedType && accessor.optInt("componentType") == 5126) {
                "Ожидается float accessor типа $expectedType"
            }
            require(!accessor.has("sparse")) { "Sparse accessors пока не поддерживаются" }
            val viewIndex = accessor.optInt("bufferView", -1)
            require(viewIndex in 0 until views.length()) { "Accessor bufferView отсутствует" }
            val view = views.getJSONObject(viewIndex)
            require(view.optInt("buffer", 0) == 0) { "Поддерживается только встроенный BIN buffer" }
            val components = when (expectedType) {
                "SCALAR" -> 1
                "VEC3" -> 3
                "VEC4" -> 4
                "MAT4" -> 16
                else -> error("Unsupported accessor type")
            }
            val count = accessor.optInt("count", -1)
            require(count in 1..262144) { "Accessor count exceeds import limits" }
            val elementBytes = components * 4
            val stride = view.optInt("byteStride", elementBytes)
            require(stride >= elementBytes && stride <= 252) { "Invalid accessor stride" }
            val viewOffset = view.optInt("byteOffset", 0)
            val viewLength = view.optInt("byteLength", -1)
            val offset = accessor.optInt("byteOffset", 0)
            val end = offset.toLong() + (count - 1L) * stride + elementBytes
            require(viewOffset >= 0 && viewLength >= 0 && viewOffset.toLong() + viewLength <= declaredBin &&
                offset >= 0 && end <= viewLength) { "Accessor exceeds BIN bufferView" }
            val start = viewOffset + offset
            val result = ArrayList<Float>(count * components)
            repeat(count) { i ->
                repeat(components) { j ->
                    val value = ByteBuffer.wrap(bin, start + i * stride + j * 4, 4)
                        .order(ByteOrder.LITTLE_ENDIAN).float
                    require(value.isFinite()) { "Accessor contains non-finite value" }
                    result += value
                }
            }
            return result
        }

        fun readSkinAttribute(index: Int, expectedType: String, jointsAttribute: Boolean): List<List<Float>> {
            require(index in 0 until accessors.length()) { "Skin attribute accessor index out of range" }
            val accessor = accessors.getJSONObject(index)
            require(accessor.optString("type") == expectedType && !accessor.has("sparse")) {
                "Skin attribute must be a non-sparse $expectedType accessor"
            }
            val componentType = accessor.optInt("componentType", -1)
            require(if (jointsAttribute) componentType == 5121 || componentType == 5123
                else componentType == 5126 || componentType == 5121 || componentType == 5123) {
                "Unsupported skin attribute component type"
            }
            if (!jointsAttribute && componentType != 5126) {
                require(accessor.optBoolean("normalized", false)) { "Integer WEIGHTS_0 accessor must be normalized" }
            }
            if (jointsAttribute) require(!accessor.optBoolean("normalized", false)) { "JOINTS_0 must not be normalized" }
            val viewIndex = accessor.optInt("bufferView", -1)
            require(viewIndex in 0 until views.length()) { "Skin attribute bufferView is missing" }
            val view = views.getJSONObject(viewIndex)
            require(view.optInt("buffer", 0) == 0) { "Only embedded BIN buffer 0 is supported" }
            val count = accessor.optInt("count", -1)
            require(count in 1..262144) { "Skin attribute count exceeds import limits" }
            val componentSize = when (componentType) { 5121 -> 1; 5123 -> 2; 5126 -> 4; else -> error("Unsupported component type") }
            val elementBytes = 4 * componentSize
            val stride = view.optInt("byteStride", elementBytes)
            require(stride >= elementBytes && stride <= 252) { "Invalid skin attribute stride" }
            val viewOffset = view.optInt("byteOffset", 0)
            val viewLength = view.optInt("byteLength", -1)
            val offset = accessor.optInt("byteOffset", 0)
            val end = offset.toLong() + (count - 1L) * stride + elementBytes
            require(viewOffset >= 0 && viewLength >= 0 && viewOffset.toLong() + viewLength <= declaredBin &&
                offset >= 0 && end <= viewLength) { "Skin attribute exceeds BIN bufferView" }
            val start = viewOffset + offset
            return List(count) { vertex ->
                List(4) { component ->
                    val at = start + vertex * stride + component * componentSize
                    when (componentType) {
                        5121 -> (bin[at].toInt() and 0xff).toFloat() /
                            if (jointsAttribute) 1f else 255f
                        5123 -> (ByteBuffer.wrap(bin, at, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff).toFloat() /
                            if (jointsAttribute) 1f else 65535f
                        5126 -> ByteBuffer.wrap(bin, at, 4).order(ByteOrder.LITTLE_ENDIAN).float
                        else -> error("Unsupported component type")
                    }.also { require(it.isFinite()) { "Skin attribute contains non-finite value" } }
                }
            }
        }

        val nodesJson = root.optJSONArray("nodes") ?: JSONArray()
        require(nodesJson.length() <= 4096) { "Слишком много узлов glTF" }
        val parents = IntArray(nodesJson.length()) { -1 }
        for (i in 0 until nodesJson.length()) {
            val children = nodesJson.getJSONObject(i).optJSONArray("children") ?: JSONArray()
            for (j in 0 until children.length()) {
                val child = children.getInt(j)
                require(child in parents.indices && child != i && parents[child] == -1) {
                    "Некорректная или повторная связь родитель/потомок"
                }
                parents[child] = i
            }
        }
        val nodes = (0 until nodesJson.length()).map { i ->
            val item = nodesJson.getJSONObject(i)
            val t = item.optJSONArray("translation") ?: JSONArray(listOf(0.0, 0.0, 0.0))
            val r = item.optJSONArray("rotation") ?: JSONArray(listOf(0.0, 0.0, 0.0, 1.0))
            val s = item.optJSONArray("scale") ?: JSONArray(listOf(1.0, 1.0, 1.0))
            require(t.length() == 3 && r.length() == 4 && s.length() == 3) { "Некорректный transform узла $i" }
            val translation = (0..2).map { t.getDouble(it).toFloat() }
            val rotation = (0..3).map { r.getDouble(it).toFloat() }
            val scale = (0..2).map { s.getDouble(it).toFloat() }
            require((translation + rotation + scale).all { it.isFinite() }) { "Некорректный transform узла $i" }
            val qLength = kotlin.math.sqrt(rotation.sumOf { (it * it).toDouble() }).toFloat()
            require(qLength > 1e-6f) { "Нулевой quaternion у узла $i" }
            Node(i, item.optString("name", "Node ${i + 1}").take(80), parents[i].takeIf { it >= 0 },
                translation, rotation, scale)
        }

        val skinsJson = root.optJSONArray("skins") ?: JSONArray()
        require(skinsJson.length() <= 64) { "Слишком много skin-объектов" }
        val skins = (0 until skinsJson.length()).map { i ->
            val item = skinsJson.getJSONObject(i)
            val jointsJson = item.optJSONArray("joints") ?: error("Skin $i has no joints")
            require(jointsJson.length() in 1..256) { "Skin должен содержать от 1 до 256 костей" }
            val joints = (0 until jointsJson.length()).map { jointsJson.getInt(it) }
            require(joints.all { it in nodes.indices } && joints.toSet().size == joints.size) {
                "Skin содержит отсутствующие или повторяющиеся кости"
            }
            val inverseIndex = item.optInt("inverseBindMatrices", -1)
            val matrices = if (inverseIndex >= 0) readFloatAccessor(inverseIndex, "MAT4").chunked(16) else
                List(joints.size) { listOf(1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 0f,0f,0f,1f) }
            require(matrices.size == joints.size && matrices.all { matrix -> matrix.size == 16 && matrix.all { it.isFinite() } }) {
                "Количество inverse bind matrices не совпадает с количеством костей"
            }
            val skeleton = item.optInt("skeleton", -1).takeIf { it >= 0 }
            require(skeleton == null || skeleton in nodes.indices) { "Skin skeleton root отсутствует" }
            Skin(item.optString("name", "Skin ${i + 1}").take(80), skeleton, joints, matrices)
        }

        val animationsJson = root.optJSONArray("animations") ?: JSONArray()
        require(animationsJson.length() <= 128) { "Слишком много animation clips" }
        val animations = (0 until animationsJson.length()).map { ai ->
            val item = animationsJson.getJSONObject(ai)
            val samplerJson = item.optJSONArray("samplers") ?: error("Animation $ai has no samplers")
            val channelJson = item.optJSONArray("channels") ?: error("Animation $ai has no channels")
            require(samplerJson.length() in 1..512 && channelJson.length() in 1..2048) {
                "Animation превышает лимиты sampler/channel"
            }
            val samplers = (0 until samplerJson.length()).map { si ->
                val sampler = samplerJson.getJSONObject(si)
                val input = readFloatAccessor(sampler.getInt("input"), "SCALAR")
                val interpolation = sampler.optString("interpolation", "LINEAR")
                require(interpolation in setOf("LINEAR", "STEP", "CUBICSPLINE")) { "Unsupported interpolation $interpolation" }
                require(input.isNotEmpty() && input.first() >= 0f && input.zipWithNext().all { it.first < it.second }) {
                    "Временные метки анимации должны строго возрастать"
                }
                val outputIndex = sampler.getInt("output")
                val outputAccessor = accessors.getJSONObject(outputIndex)
                val outputType = outputAccessor.optString("type")
                val components = when (outputType) { "VEC3" -> 3; "VEC4" -> 4; else -> error("Animation output must be VEC3 or VEC4") }
                val output = readFloatAccessor(outputIndex, outputType)
                val multiplier = if (interpolation == "CUBICSPLINE") 3 else 1
                require(output.size == input.size * components * multiplier) { "Animation sampler output count mismatch" }
                AnimationSampler(input, output, interpolation, components)
            }
            val channels = (0 until channelJson.length()).map { ci ->
                val channel = channelJson.getJSONObject(ci)
                val target = channel.optJSONObject("target") ?: error("Animation channel target is missing")
                val node = target.optInt("node", -1)
                val path = target.optString("path")
                val samplerIndex = channel.optInt("sampler", -1)
                require(node in nodes.indices && samplerIndex in samplers.indices) { "Animation channel target/sampler out of range" }
                require(path in setOf("translation", "rotation", "scale")) { "Unsupported animation target path: $path" }
                val expectedComponents = if (path == "rotation") 4 else 3
                require(samplers[samplerIndex].componentCount == expectedComponents) { "Animation channel output dimension mismatch" }
                AnimationChannel(samplerIndex, node, path)
            }
            val duration = samplers.maxOf { it.inputTimes.last() }
            Animation(item.optString("name", "Animation ${ai + 1}").take(80), samplers, channels, duration)
        }
        val meshesJson = root.optJSONArray("meshes") ?: JSONArray()
        val meshSkinBindings = mutableListOf<MeshSkinBinding>()
        for (nodeIndex in 0 until nodesJson.length()) {
            val nodeJson = nodesJson.getJSONObject(nodeIndex)
            if (!nodeJson.has("mesh") || !nodeJson.has("skin")) continue
            val meshIndex = nodeJson.getInt("mesh")
            val skinIndex = nodeJson.getInt("skin")
            require(meshIndex in 0 until meshesJson.length() && skinIndex in skins.indices) {
                "Skinned node references a missing mesh or skin"
            }
            val primitives = meshesJson.getJSONObject(meshIndex).optJSONArray("primitives")
                ?: error("Skinned mesh has no primitives")
            for (primitiveIndex in 0 until primitives.length()) {
                val attributes = primitives.getJSONObject(primitiveIndex).optJSONObject("attributes")
                    ?: error("Skinned primitive has no attributes")
                require(attributes.has("JOINTS_0") == attributes.has("WEIGHTS_0")) {
                    "JOINTS_0 and WEIGHTS_0 must be provided together"
                }
                if (!attributes.has("JOINTS_0")) continue
                val joints = readSkinAttribute(attributes.getInt("JOINTS_0"), "VEC4", jointsAttribute = true)
                val weights = readSkinAttribute(attributes.getInt("WEIGHTS_0"), "VEC4", jointsAttribute = false)
                require(joints.size == weights.size) { "JOINTS_0/WEIGHTS_0 vertex count mismatch" }
                val influences = joints.indices.map { vertex ->
                    val jointIndices = joints[vertex].map { value ->
                        require(value >= 0f && value <= Int.MAX_VALUE.toFloat() && value % 1f == 0f) {
                            "JOINTS_0 contains an invalid joint index"
                        }
                        value.toInt().also { require(it in skins[skinIndex].joints.indices) {
                            "Vertex references a joint outside the skin"
                        } }
                    }
                    val rawWeights = weights[vertex].map { it.coerceAtLeast(0f) }
                    val total = rawWeights.sum()
                    require(total.isFinite() && total > 1e-8f) { "Vertex has zero total skin weight" }
                    VertexInfluence(jointIndices, rawWeights.map { it / total })
                }
                meshSkinBindings += MeshSkinBinding(nodeIndex, meshIndex, skinIndex, primitiveIndex, influences)
            }
        }
        return Rig(nodes, skins, animations, meshSkinBindings)
    }
}
