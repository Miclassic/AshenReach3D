package com.ella.ai

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Deterministic CPU reference implementation for glTF skeletal pose evaluation.
 * Matrices are column-major, matching glTF. This class is intentionally independent
 * from the renderer so its math can be verified before viewport integration.
 */
object SkeletalAnimationRuntime {
    data class Transform(
        val translation: FloatArray = floatArrayOf(0f, 0f, 0f),
        val rotation: FloatArray = floatArrayOf(0f, 0f, 0f, 1f),
        val scale: FloatArray = floatArrayOf(1f, 1f, 1f)
    )

    data class Influence(val joints: IntArray, val weights: FloatArray) {
        init {
            require(joints.size == 4 && weights.size == 4)
            require(joints.all { it >= 0 })
            require(weights.all { it.isFinite() && it >= 0f })
            require(weights.sum() > 1e-8f)
        }
    }

    data class DeformedMesh(val positions: List<Float>, val normals: List<Float>)

    /** Sample one glTF sampler at a clip-local time, including cubic spline Hermite tracks. */
    fun sample(sampler: GlbRigImporter.AnimationSampler, timeSeconds: Float, rotation: Boolean = false): FloatArray {
        require(sampler.componentCount == 3 || sampler.componentCount == 4)
        require(timeSeconds.isFinite()) { "Animation sample time must be finite" }
        require(sampler.inputTimes.isNotEmpty())
        require(sampler.inputTimes.all { it.isFinite() && it >= 0f } &&
            sampler.inputTimes.zipWithNext().all { it.first < it.second }) {
            "Animation sampler times must be finite and strictly increasing"
        }
        val expectedValues = sampler.inputTimes.size * sampler.componentCount *
            if (sampler.interpolation == "CUBICSPLINE") 3 else 1
        require(sampler.interpolation in setOf("LINEAR", "STEP", "CUBICSPLINE") &&
            sampler.outputValues.size == expectedValues &&
            sampler.outputValues.all { it.isFinite() }) {
            "Animation sampler output does not match its interpolation and key count"
        }
        val times = sampler.inputTimes
        val components = sampler.componentCount
        val cubic = sampler.interpolation == "CUBICSPLINE"
        val keyStride = components * if (cubic) 3 else 1
        val t = timeSeconds.coerceIn(times.first(), times.last())
        var left = 0
        while (left + 1 < times.size && times[left + 1] <= t) left++
        if (left == times.lastIndex) {
            val value = valueAt(sampler, left, if (cubic) 1 else 0, components)
            return if (rotation) normalizeQuaternion(value) else value
        }
        val right = left + 1
        val dt = times[right] - times[left]
        val u = ((t - times[left]) / dt).coerceIn(0f, 1f)
        val a = valueAt(sampler, left, if (cubic) 1 else 0, components)
        val b = valueAt(sampler, right, if (cubic) 1 else 0, components)
        val result = when (sampler.interpolation) {
            "STEP" -> a
            "LINEAR" -> if (rotation) slerp(a, b, u) else FloatArray(components) { a[it] + (b[it] - a[it]) * u }
            "CUBICSPLINE" -> {
                val outTangent = valueAt(sampler, left, 2, components)
                val inTangent = valueAt(sampler, right, 0, components)
                val u2 = u * u; val u3 = u2 * u
                val h00 = 2f*u3 - 3f*u2 + 1f
                val h10 = u3 - 2f*u2 + u
                val h01 = -2f*u3 + 3f*u2
                val h11 = u3 - u2
                FloatArray(components) { i ->
                    h00*a[i] + h10*dt*outTangent[i] + h01*b[i] + h11*dt*inTangent[i]
                }
            }
            else -> error("Unsupported interpolation ${sampler.interpolation}")
        }
        return if (rotation) normalizeQuaternion(result) else result
    }

    private fun valueAt(s: GlbRigImporter.AnimationSampler, key: Int, part: Int, components: Int): FloatArray {
        val stride = components * if (s.interpolation == "CUBICSPLINE") 3 else 1
        val start = key * stride + part * components
        return FloatArray(components) { s.outputValues[start + it] }
    }

    fun evaluate(rig: GlbRigImporter.Rig, animationIndex: Int, timeSeconds: Float): List<FloatArray> {
        require(animationIndex in rig.animations.indices)
        val animation = rig.animations[animationIndex]
        val locals = rig.nodes.map { Transform(it.translation.toFloatArray(), normalizeQuaternion(it.rotation.toFloatArray()), it.scale.toFloatArray()) }.toMutableList()
        animation.channels.forEach { channel ->
            val sampler = animation.samplers[channel.samplerIndex]
            val value = sample(sampler, timeSeconds, channel.path == "rotation")
            val old = locals[channel.targetNode]
            locals[channel.targetNode] = when (channel.path) {
                "translation" -> old.copy(translation = value)
                "rotation" -> old.copy(rotation = value)
                "scale" -> old.copy(scale = value)
                else -> old
            }
        }
        val worlds = MutableList(rig.nodes.size) { identity() }
        val visiting = BooleanArray(rig.nodes.size)
        val done = BooleanArray(rig.nodes.size)
        fun resolve(index: Int): FloatArray {
            if (done[index]) return worlds[index]
            require(!visiting[index]) { "Cycle in node hierarchy" }
            visiting[index] = true
            val local = compose(locals[index])
            val parent = rig.nodes[index].parentIndex
            require(parent == null || parent in rig.nodes.indices) { "Node references a missing parent" }
            worlds[index] = if (parent == null) local else multiply(resolve(parent), local)
            visiting[index] = false
            done[index] = true
            return worlds[index]
        }
        rig.nodes.indices.forEach { resolve(it) }
        return worlds
    }

    fun skinMatrices(rig: GlbRigImporter.Rig, skinIndex: Int, worldMatrices: List<FloatArray>): List<FloatArray> {
        require(skinIndex in rig.skins.indices)
        val skin = rig.skins[skinIndex]
        require(worldMatrices.size == rig.nodes.size)
        return skin.joints.indices.map { joint ->
            multiply(worldMatrices[skin.joints[joint]], skin.inverseBindMatrices[joint].toFloatArray())
        }
    }

    /** Linear-blend skinning. Vertices with zero-weight slots ignore those joint indices. */
    fun deform(
        positions: List<Float>, normals: List<Float>, influences: List<Influence>, jointMatrices: List<FloatArray>
    ): DeformedMesh {
        require(positions.isNotEmpty() && positions.size % 3 == 0)
        require(normals.isEmpty() || normals.size == positions.size)
        require(influences.size == positions.size / 3)
        require(jointMatrices.all { it.size == 16 })
        val outP = ArrayList<Float>(positions.size)
        val outN = ArrayList<Float>(normals.size)
        for (v in influences.indices) {
            val p = FloatArray(3); val n = FloatArray(3)
            val influence = influences[v]
            val total = influence.weights.sum()
            for (slot in 0..3) {
                val weight = influence.weights[slot] / total
                if (weight <= 0f) continue
                val joint = influence.joints[slot]
                require(joint in jointMatrices.indices) { "Vertex references a missing joint" }
                val m = jointMatrices[joint]
                val x = positions[v*3]; val y = positions[v*3+1]; val z = positions[v*3+2]
                p[0] += (m[0]*x + m[4]*y + m[8]*z + m[12]) * weight
                p[1] += (m[1]*x + m[5]*y + m[9]*z + m[13]) * weight
                p[2] += (m[2]*x + m[6]*y + m[10]*z + m[14]) * weight
                if (normals.isNotEmpty()) {
                    val nx=normals[v*3]; val ny=normals[v*3+1]; val nz=normals[v*3+2]
                    n[0] += (m[0]*nx + m[4]*ny + m[8]*nz) * weight
                    n[1] += (m[1]*nx + m[5]*ny + m[9]*nz) * weight
                    n[2] += (m[2]*nx + m[6]*ny + m[10]*nz) * weight
                }
            }
            outP.addAll(p.toList())
            if (normals.isNotEmpty()) {
                val length = sqrt(n.sumOf { (it*it).toDouble() }).toFloat()
                if (length > 1e-8f) for (i in 0..2) n[i] /= length
                outN.addAll(n.toList())
            }
        }
        return DeformedMesh(outP, outN)
    }

    private fun identity() = floatArrayOf(1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 0f,0f,0f,1f)
    private fun compose(t: Transform): FloatArray {
        val q = normalizeQuaternion(t.rotation)
        val x=q[0]; val y=q[1]; val z=q[2]; val w=q[3]
        val x2=x+x; val y2=y+y; val z2=z+z
        val xx=x*x2; val xy=x*y2; val xz=x*z2; val yy=y*y2; val yz=y*z2; val zz=z*z2
        val wx=w*x2; val wy=w*y2; val wz=w*z2
        val sx=t.scale[0]; val sy=t.scale[1]; val sz=t.scale[2]
        return floatArrayOf(
            (1f-(yy+zz))*sx, (xy+wz)*sx, (xz-wy)*sx, 0f,
            (xy-wz)*sy, (1f-(xx+zz))*sy, (yz+wx)*sy, 0f,
            (xz+wy)*sz, (yz-wx)*sz, (1f-(xx+yy))*sz, 0f,
            t.translation[0],t.translation[1],t.translation[2],1f
        )
    }
    private fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out=FloatArray(16)
        for (c in 0..3) for (r in 0..3) out[c*4+r]=(0..3).sumOf { k -> (a[k*4+r]*b[c*4+k]).toDouble() }.toFloat()
        return out
    }
    private fun normalizeQuaternion(q: FloatArray): FloatArray {
        require(q.size == 4)
        val length=sqrt(q.sumOf { (it*it).toDouble() }).toFloat()
        require(length > 1e-8f && length.isFinite())
        return FloatArray(4) { q[it]/length }
    }
    private fun slerp(a: FloatArray, b0: FloatArray, t: Float): FloatArray {
        var b=b0.copyOf()
        var dot=(0..3).sumOf { (a[it]*b[it]).toDouble() }.toFloat()
        if(dot<0f){b=FloatArray(4){-b[it]};dot=-dot}
        if(dot>0.9995f) return normalizeQuaternion(FloatArray(4){a[it]+(b[it]-a[it])*t})
        val theta=kotlin.math.acos(dot.coerceIn(-1f,1f)); val sinTheta=kotlin.math.sin(theta)
        val wa=kotlin.math.sin((1f-t)*theta)/sinTheta; val wb=kotlin.math.sin(t*theta)/sinTheta
        return normalizeQuaternion(FloatArray(4){a[it]*wa+b[it]*wb})
    }
}
