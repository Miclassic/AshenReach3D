package com.ella.ai

/**
 * Converts glTF skin matrices into Ella's normalized model coordinate space.
 *
 * A glTF skin matrix maps a mesh-local vertex through the joint's world pose and
 * inverse-bind matrix. Ella's importer then applies a common normalization matrix
 * (centering, optional Z-up conversion, and scale). Applying that same matrix here
 * keeps animated vertices in the exact coordinate space used by static imports.
 */
object GlbSkinningSpace {
    fun normalizedJointMatrices(
        worldJointMatrices: List<FloatArray>,
        inverseBindMatrices: List<List<Float>>,
        modelNormalizationMatrix: List<Float>
    ): List<FloatArray> {
        require(modelNormalizationMatrix.size == 16 && modelNormalizationMatrix.all { it.isFinite() }) {
            "Model normalization matrix must contain 16 finite values"
        }
        require(worldJointMatrices.size == inverseBindMatrices.size) {
            "World joint and inverse-bind matrix counts must match"
        }
        val normalization = modelNormalizationMatrix.toFloatArray()
        return worldJointMatrices.indices.map { index ->
            val world = worldJointMatrices[index]
            val inverseBind = inverseBindMatrices[index]
            require(world.size == 16 && world.all { it.isFinite() }) {
                "World joint matrix must contain 16 finite values"
            }
            require(inverseBind.size == 16 && inverseBind.all { it.isFinite() }) {
                "Inverse-bind matrix must contain 16 finite values"
            }
            multiply(normalization, multiply(world, inverseBind.toFloatArray()))
        }
    }

    /** Column-major 4x4 multiplication, matching glTF and SkeletalAnimationRuntime. */
    private fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (column in 0..3) for (row in 0..3) {
            out[column * 4 + row] = (0..3).sumOf { k ->
                (a[k * 4 + row] * b[column * 4 + k]).toDouble()
            }.toFloat()
        }
        return out
    }
}
