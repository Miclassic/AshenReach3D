package com.ella.ai

/**
 * Deterministic CPU skinning pipeline joining the persisted rig, source mesh,
 * animation pose and Ella coordinate normalization. This is a verified CPU
 * evaluation layer; it does not imply that Vulkan playback is connected.
 */
object GlbSkinningEvaluator {
    fun evaluate(
        rig: GlbRigImporter.Rig,
        source: GlbSkinningSourceData,
        bindingIndex: Int,
        animationIndex: Int,
        timeSeconds: Float
    ): SkeletalAnimationRuntime.DeformedMesh {
        require(timeSeconds.isFinite()) { "Skinning time must be finite" }
        require(bindingIndex in rig.meshSkinBindings.indices) { "Skin binding index is out of range" }
        val binding = rig.meshSkinBindings[bindingIndex]
        require(binding.skinIndex in rig.skins.indices) { "Skin binding references a missing skin" }
        require(binding.influences.size == source.mesh.vertexCount) {
            "Skin influence count does not match source mesh vertex count"
        }
        val worldMatrices = SkeletalAnimationRuntime.evaluate(rig, animationIndex, timeSeconds)
        val skinMatrices = SkeletalAnimationRuntime.skinMatrices(rig, binding.skinIndex, worldMatrices)
        val normalizedMatrices = GlbSkinningSpace.normalizedJointMatrices(
            skinMatrices, rig.skins[binding.skinIndex].inverseBindMatrices,
            source.modelNormalizationMatrix
        )
        val influences = binding.influences.map { influence ->
            SkeletalAnimationRuntime.Influence(
                influence.joints.toIntArray(),
                influence.weights.toFloatArray()
            )
        }
        return SkeletalAnimationRuntime.deform(
            source.mesh.positions,
            source.mesh.normals,
            influences,
            normalizedMatrices
        )
    }
}
