package com.ella.ai

/**
 * Deterministic CPU skinning pipeline joining the persisted rig, source mesh,
 * animation pose and Ella coordinate normalization. Ella Studio uploads these
 * deformed frames to the native viewport mesh; deformation itself runs on CPU.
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
        return evaluate(rig, source, bindingIndex, worldMatrices)
    }

    /** Reuses one evaluated pose across every skinned primitive in the same rig. */
    fun evaluate(
        rig: GlbRigImporter.Rig,
        source: GlbSkinningSourceData,
        bindingIndex: Int,
        worldMatrices: List<FloatArray>
    ): SkeletalAnimationRuntime.DeformedMesh {
        require(bindingIndex in rig.meshSkinBindings.indices) { "Skin binding index is out of range" }
        require(worldMatrices.size == rig.nodes.size) { "Pose node count does not match rig" }
        val binding = rig.meshSkinBindings[bindingIndex]
        require(binding.skinIndex in rig.skins.indices) { "Skin binding references a missing skin" }
        require(binding.influences.size == source.mesh.vertexCount) {
            "Skin influence count does not match source mesh vertex count"
        }
        val skin = rig.skins[binding.skinIndex]
        val worldJointMatrices = skin.joints.map { jointNodeIndex ->
            require(jointNodeIndex in worldMatrices.indices) { "Skin references a missing joint node" }
            worldMatrices[jointNodeIndex]
        }
        val normalizedMatrices = GlbSkinningSpace.normalizedJointMatrices(
            worldJointMatrices, skin.inverseBindMatrices, source.modelNormalizationMatrix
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
