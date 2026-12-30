package com.ella.ai

import org.junit.Assert.*
import org.junit.Test

class SkeletalAnimationRuntimeTest {
    @Test fun samplesLinearAndStepTracksAtBoundaries() {
        val linear = GlbRigImporter.AnimationSampler(
            listOf(0f, 2f), listOf(0f, 0f, 0f, 4f, 2f, -2f), "LINEAR", 3
        )
        assertArrayEquals(floatArrayOf(2f, 1f, -1f), SkeletalAnimationRuntime.sample(linear, 1f), 1e-5f)
        assertArrayEquals(floatArrayOf(4f, 2f, -2f), SkeletalAnimationRuntime.sample(linear, 9f), 1e-5f)
        val step = linear.copy(interpolation = "STEP")
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), SkeletalAnimationRuntime.sample(step, 1.99f), 1e-5f)
    }

    @Test fun evaluatesNodeHierarchyAndBuildsSkinMatrices() {
        val identity = listOf(1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 0f,0f,0f,1f)
        val rig = GlbRigImporter.Rig(
            nodes = listOf(
                GlbRigImporter.Node(0, "root", null, listOf(1f,0f,0f), listOf(0f,0f,0f,1f), listOf(1f,1f,1f)),
                GlbRigImporter.Node(1, "joint", 0, listOf(0f,2f,0f), listOf(0f,0f,0f,1f), listOf(1f,1f,1f))
            ),
            skins = listOf(GlbRigImporter.Skin("skin", 0, listOf(1), listOf(identity))),
            animations = listOf(GlbRigImporter.Animation("idle", emptyList(), emptyList(), 0f))
        )
        val world = SkeletalAnimationRuntime.evaluate(rig, 0, 0f)
        assertEquals(1f, world[1][12], 1e-5f)
        assertEquals(2f, world[1][13], 1e-5f)
        val skin = SkeletalAnimationRuntime.skinMatrices(rig, 0, world).single()
        assertEquals(1f, skin[12], 1e-5f)
        assertEquals(2f, skin[13], 1e-5f)
    }

    @Test fun cpuSkinningAppliesWeightedJointTransformAndNormalizesWeights() {
        val translate = floatArrayOf(1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 3f,0f,0f,1f)
        val result = SkeletalAnimationRuntime.deform(
            positions = listOf(1f,2f,3f),
            normals = listOf(0f,1f,0f),
            influences = listOf(SkeletalAnimationRuntime.Influence(intArrayOf(0,0,0,0), floatArrayOf(0.25f,0.25f,0.25f,0.25f))),
            jointMatrices = listOf(translate)
        )
        assertEquals(listOf(4f,2f,3f), result.positions)
        assertEquals(listOf(0f,1f,0f), result.normals)
    }

    @Test fun rejectsMissingJointAndZeroInfluence() {
        try {
            SkeletalAnimationRuntime.Influence(intArrayOf(0,0,0,0), floatArrayOf(0f,0f,0f,0f))
            fail("zero weights must be rejected")
        } catch (_: IllegalArgumentException) { }
        try {
            SkeletalAnimationRuntime.deform(
                listOf(0f,0f,0f), emptyList(),
                listOf(SkeletalAnimationRuntime.Influence(intArrayOf(1,0,0,0), floatArrayOf(1f,0f,0f,0f))),
                emptyList()
            )
            fail("missing joint must be rejected")
        } catch (_: IllegalArgumentException) { }
    }
}
