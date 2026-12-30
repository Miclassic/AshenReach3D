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

    data class Rig(
        val nodes: List<Node>,
        val skins: List<Skin>,
        val animations: List<Animation>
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
            }).toString()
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
        return Rig(nodes, skins, animations)
    }
}
